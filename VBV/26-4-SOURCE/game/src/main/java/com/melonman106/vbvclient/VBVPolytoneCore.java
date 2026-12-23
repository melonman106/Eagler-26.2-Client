package com.melonman106.vbvclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The parts of Polytone's resource-pack format that need no game classes: colour files, colormap
 * definitions, their sampler expressions, targeting and the PNG header.
 *
 * <p>Polytone is a client mod that lets a resource pack change colours the game normally
 * hard-codes: block and biome tints, map colours, particles, dyes and more. This client cannot run
 * a Fabric mod, so the pack files are read directly. The format follows Polytone's wiki (used as a
 * behavioural reference only; its code is GPL and none of it was copied). What is actually applied
 * is listed in {@code docs/polytone.md}: block colormaps, the four biome colour functions, and map
 * colours. Sounds, particles, GUI edits, lightmaps, custom sky and biome variant textures are not
 * ported.</p>
 *
 * <p>Everything here is dependency-light on purpose: Gson plus the JDK. A rule that cannot be
 * understood is rejected with a message instead of producing a guessed colour, and the client
 * keeps the vanilla one.</p>
 */
public final class VBVPolytoneCore {
    /** {@code default_color} was not given; the centre pixel is used, as Polytone documents. */
    public static final int DEFAULT_COLOR = Integer.MIN_VALUE;
    /** Tint indexes above this are so rare that reading them would only cost memory. */
    public static final int MAX_TINT_INDEX = 7;
    /** A colormap is normally 256x256; pack sunset strips reach 9600px before downsampling. */
    public static final int MAX_TEXTURE_SIDE = 16384;

    /** Map colour ids 0..61, in {@code MapColor}'s own order. */
    private static final String[] MATERIALS = {
        "none", "grass", "sand", "wool", "fire", "ice", "metal", "plant",
        "snow", "clay", "dirt", "stone", "water", "wood", "quartz", "color_orange",
        "color_magenta", "color_light_blue", "color_yellow", "color_light_green", "color_pink",
        "color_gray", "color_light_gray", "color_cyan", "color_purple", "color_blue",
        "color_brown", "color_green", "color_red", "color_black", "gold", "diamond",
        "lapis", "emerald", "podzol", "nether", "terracotta_white", "terracotta_orange",
        "terracotta_magenta", "terracotta_light_blue", "terracotta_yellow",
        "terracotta_light_green", "terracotta_pink", "terracotta_gray", "terracotta_light_gray",
        "terracotta_cyan", "terracotta_purple", "terracotta_blue", "terracotta_brown",
        "terracotta_green", "terracotta_red", "terracotta_black", "crimson_nylium",
        "crimson_stem", "crimson_hyphae", "warped_nylium", "warped_stem", "warped_hyphae",
        "warped_wart_block", "deepslate", "raw_iron", "glow_lichen",
    };

    private VBVPolytoneCore() {}

    // ------------------------------------------------------------------------------------------------
    // Colours.

    /**
     * Every colour a {@code colors.json} defines, as dotted keys ({@code map.grass},
     * {@code dye.white.firework}). Nested objects are flattened; values that are not colours (a
     * colormap reference, a boolean, an array) are left out.
     */
    public static Map<String, Integer> colors(JsonObject root) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (root != null) flatten("", root, out, 0);
        return out;
    }

    private static void flatten(String prefix, JsonObject object, Map<String, Integer> out, int depth) {
        if (depth > 6) return;
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            String name = key(entry.getKey());
            if (name.isEmpty()) continue;
            String full = prefix.isEmpty() ? name : prefix + "." + name;
            JsonElement value = entry.getValue();
            if (value == null || value.isJsonNull()) continue;
            if (value.isJsonObject()) {
                flatten(full, value.getAsJsonObject(), out, depth + 1);
                continue;
            }
            if (!value.isJsonPrimitive()) continue;
            JsonPrimitive primitive = value.getAsJsonPrimitive();
            Integer color = primitive.isNumber()
                ? Integer.valueOf(primitive.getAsInt())
                : color(primitive.getAsString());
            if (color != null) out.put(full, color);
        }
    }

    /** A {@code color.properties} file: {@code name = value}, one per line, {@code #}/{@code !} comments. */
    public static Map<String, Integer> properties(String text) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (text == null) return out;
        for (String line : text.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) continue;
            int split = trimmed.indexOf('=');
            if (split <= 0 || split >= trimmed.length() - 1) continue;
            String name = key(trimmed.substring(0, split));
            Integer value = color(trimmed.substring(split + 1));
            if (!name.isEmpty() && value != null) out.put(name, value);
        }
        return out;
    }

    /**
     * The implicit texture tints that exist for a block modifier: {@code -1} for {@code base.png},
     * then each index whose exact {@code base_<tint>.png} exists. A plain texture is not repeated
     * for every index.
     */
    public static List<Integer> implicitTints(Set<String> paths, String base, int maxTint) {
        List<Integer> out = new ArrayList<>();
        if (paths == null || base == null) return out;
        if (paths.contains(base + ".png")) out.add(-1);
        for (int tint = 0; tint <= maxTint; tint++) {
            if (paths.contains(base + "_" + tint + ".png")) out.add(tint);
        }
        return out;
    }

    /**
     * Parses one colour. A leading {@code #} or {@code 0x} means hexadecimal, as does a bare value
     * with a letter in it ({@code 62803d}); a bare number is decimal ({@code 23532}), which is how
     * Polytone and OptiFine packs write them. Six hex digits are opaque, eight carry alpha.
     *
     * @return the ARGB colour, or null when the text is not one
     */
    public static Integer color(String raw) {
        if (raw == null) return null;
        String text = raw.trim();
        if (text.isEmpty()) return null;
        boolean hex = false;
        if (text.startsWith("#")) {
            hex = true;
            text = text.substring(1);
        } else if (text.length() > 2 && (text.startsWith("0x") || text.startsWith("0X"))) {
            hex = true;
            text = text.substring(2);
        }
        boolean negative = false;
        if (text.startsWith("-")) {
            negative = true;
            text = text.substring(1);
        } else if (text.startsWith("+")) {
            text = text.substring(1);
        }
        if (text.isEmpty() || text.length() > 8) return null;
        boolean letters = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean digit = c >= '0' && c <= '9';
            boolean letter = (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!digit && !letter) return null;
            letters |= letter;
        }
        if (!hex) hex = letters;
        try {
            if (hex) {
                long value = Long.parseLong(text, 16);
                return text.length() == 8 ? Integer.valueOf((int) value) : Integer.valueOf(0xFF000000 | (int) value);
            }
            long value = Long.parseLong((negative ? "-" : "") + text, 10);
            return Integer.valueOf((int) value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /** Keys are compared lower-case and without surrounding space, like Polytone's. */
    public static String key(String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    /** The {@code map.*} name of a {@code MapColor} id, or null when it is not a known material. */
    public static String material(int id) {
        return id >= 0 && id < MATERIALS.length ? MATERIALS[id] : null;
    }

    /** The id of a {@code map.*} material name, or -1. Accepts an optional {@code minecraft:} prefix. */
    public static int materialId(String name) {
        String wanted = key(name);
        int colon = wanted.indexOf(':');
        if (colon >= 0) wanted = wanted.substring(colon + 1);
        for (int i = 0; i < MATERIALS.length; i++) {
            if (MATERIALS[i].equals(wanted)) return i;
        }
        return -1;
    }

    /** The custom colour of a map material, when {@code colors} has one. */
    public static Integer mapColor(Map<String, Integer> colors, int materialId) {
        String name = material(materialId);
        return name == null || colors == null ? null : colors.get("map." + name);
    }

    // ------------------------------------------------------------------------------------------------
    // Targeting.

    /** Ids, tags and entries that could not be read, from a modifier's {@code targets} field. */
    public record Targets(List<String> ids, List<String> tags, List<String> rejected) {}

    /**
     * Reads {@code targets}; without one the modifier's own file name is the target, which is how
     * Polytone names a single block ({@code block_modifiers/dirt.json} → {@code minecraft:dirt}).
     */
    public static Targets targets(JsonObject json, String implicit) {
        List<String> ids = new ArrayList<>();
        List<String> tags = new ArrayList<>();
        List<String> rejected = new ArrayList<>();
        JsonElement targets = json == null ? null : json.get("targets");
        if (targets == null) {
            String id = id(implicit);
            if (id == null) {
                if (implicit != null) rejected.add(implicit);
            } else {
                ids.add(id);
            }
            return new Targets(List.copyOf(ids), List.copyOf(tags), List.copyOf(rejected));
        }
        addTargets(targets, ids, tags, rejected);
        return new Targets(List.copyOf(ids), List.copyOf(tags), List.copyOf(rejected));
    }

    private static void addTargets(JsonElement element, List<String> ids, List<String> tags, List<String> rejected) {
        if (element == null || element.isJsonNull()) return;
        if (element.isJsonArray()) {
            for (JsonElement entry : element.getAsJsonArray()) addTargets(entry, ids, tags, rejected);
            return;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            rejected.add(element.toString());
            return;
        }
        String raw = element.getAsString().trim();
        if (raw.startsWith("#")) {
            String tag = id(raw.substring(1));
            if (tag == null) rejected.add(raw);
            else tags.add(tag);
            return;
        }
        String id = id(raw);
        if (id == null) rejected.add(raw);
        else ids.add(id);
    }

    /** A normalised resource id ({@code namespace:path}), or null when it is not a valid one. */
    public static String id(String raw) {
        if (raw == null) return null;
        String text = raw.trim().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) return null;
        int colon = text.indexOf(':');
        String namespace = colon < 0 ? "minecraft" : text.substring(0, colon);
        String path = colon < 0 ? text : text.substring(colon + 1);
        if (!valid(namespace, false) || !valid(path, true)) return null;
        return namespace + ":" + path;
    }

    /**
     * The id of a Polytone data file: its namespace and file name only, without the directory
     * that says what kind of file it is. {@code davidparticles:polytone/custom_particles/pollen}
     * becomes {@code davidparticles:pollen}; {@code polytone/config_entries/rain_fx.json} becomes
     * {@code minecraft:rain_fx}.
     */
    public static String fileId(String location) {
        if (location == null) return null;
        String text = location.trim();
        if (text.isEmpty()) return null;
        int colon = text.indexOf(':');
        String namespace = colon < 0 ? "minecraft" : text.substring(0, colon);
        String path = colon < 0 ? text : text.substring(colon + 1);
        int slash = path.lastIndexOf('/');
        if (slash >= 0) path = path.substring(slash + 1);
        if (path.endsWith(".json")) path = path.substring(0, path.length() - 5);
        return id(namespace + ":" + path);
    }

    private static boolean valid(String text, boolean path) {
        if (text.isEmpty()) return false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9') || c == '_' || c == '-' || c == '.';
            if (path && c == '/') ok = true;
            if (!ok) return false;
        }
        return true;
    }

    // ------------------------------------------------------------------------------------------------
    // Colormaps.

    /** A colormap definition: the two samplers, the default colour and the two sampling flags. */
    public static final class Colormap {
        private final Expr x;
        private final Expr y;
        private final int defaultColor;
        private final boolean triangular;
        private final boolean rounds;

        private Colormap(Expr x, Expr y, int defaultColor, boolean triangular, boolean rounds) {
            this.x = x;
            this.y = y;
            this.defaultColor = defaultColor;
            this.triangular = triangular;
            this.rounds = rounds;
        }

        public boolean usesBiome() {
            return x.usesBiome() || y.usesBiome();
        }

        public boolean usesPosition() {
            return x.usesPosition() || y.usesPosition();
        }

        /** True when an axis reads a block state property, which can change at one position. */
        public boolean usesProperty() {
            return x.usesProperty() || y.usesProperty();
        }

        public int defaultColor() {
            return defaultColor;
        }

        public boolean triangular() {
            return triangular;
        }

        public boolean rounds() {
            return rounds;
        }

        /** Evaluates the two samplers; NaN when a variable was unavailable. */
        public double[] sampleAxes(Env env) {
            return new double[] {x.eval(env), y.eval(env)};
        }
    }

    /**
     * Reads a colormap object. Missing axes default to the vanilla biome sampler
     * ({@code temperature} and {@code downfall}), as the Polytone wiki describes.
     *
     * @throws IllegalArgumentException with a readable reason when a part is not supported
     */
    public static Colormap colormap(JsonObject json) {
        if (json == null) throw new IllegalArgumentException("empty colormap");
        if (json.has("color_modifier")) {
            throw new IllegalArgumentException("color_modifier expressions are not supported");
        }
        if (json.has("biomes")) {
            throw new IllegalArgumentException("biome-compound colormaps are not supported");
        }
        Map<String, Double> biomeIds = biomeIds(json.get("biome_id_mapper"));
        double textureSize = 1.0D;
        JsonElement mapper = json.get("biome_id_mapper");
        if (mapper != null && mapper.isJsonObject()) {
            JsonElement size = mapper.getAsJsonObject().get("texture_size");
            if (size != null && size.isJsonPrimitive() && size.getAsJsonPrimitive().isNumber()) {
                textureSize = size.getAsDouble();
            }
        } else if (json.has("texture_size")) {
            JsonElement size = json.get("texture_size");
            if (size != null && size.isJsonPrimitive() && size.getAsJsonPrimitive().isNumber()) {
                textureSize = size.getAsDouble();
            }
        }
        if (json.has("fallback_colormap")) {
            String fallback = axisText(json.get("fallback_colormap"), "fallback_colormap");
            if (!"original".equals(key(fallback))) {
                throw new IllegalArgumentException("fallback_colormap '" + fallback + "' is not supported");
            }
        }
        Expr x = axisExpr(axisText(json.get("x_axis"), "temperature"), biomeIds, textureSize);
        Expr y = axisExpr(axisText(json.get("y_axis"), "downfall"), biomeIds, textureSize);
        int defaultColor = DEFAULT_COLOR;
        if (json.has("default_color")) {
            Integer parsed = colorElement(json.get("default_color"));
            if (parsed == null) throw new IllegalArgumentException("default_color is not a colour");
            defaultColor = parsed;
        }
        return new Colormap(x, y, defaultColor, flag(json, "triangular", false), flag(json, "rounds", true));
    }

    private static Map<String, Double> biomeIds(JsonElement element) {
        Map<String, Double> out = new LinkedHashMap<>();
        if (element == null || !element.isJsonObject()) return out;
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
            String key = key(entry.getKey());
            if (key.equals("texture_size")) continue;
            if (key.indexOf(':') < 0) key = "minecraft:" + key;
            JsonElement value = entry.getValue();
            if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                out.put(key, value.getAsDouble());
            }
        }
        return out;
    }

    private static Expr axisExpr(String text, Map<String, Double> biomeIds, double textureSize) {
        if ("biome_id".equals(key(text)) && !biomeIds.isEmpty()) {
            return new Expr(new BiomeId(biomeIds, textureSize), true, false, false);
        }
        return expr(text);
    }

    private static String axisText(JsonElement element, String fallback) {
        if (element == null || element.isJsonNull()) return fallback;
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isNumber()) {
            return Double.toString(element.getAsDouble());
        }
        if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) {
            String text = element.getAsString().trim();
            if (text.isEmpty()) throw new IllegalArgumentException("an axis is empty");
            return text;
        }
        throw new IllegalArgumentException("an axis is not a number or an expression");
    }

    private static boolean flag(JsonObject json, String name, boolean fallback) {
        JsonElement element = json.get(name);
        if (element == null || !element.isJsonPrimitive()) return fallback;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        if (primitive.isBoolean()) return primitive.getAsBoolean();
        return Boolean.parseBoolean(primitive.getAsString());
    }

    private static Integer colorElement(JsonElement element) {
        if (element == null || !element.isJsonPrimitive()) return null;
        JsonPrimitive primitive = element.getAsJsonPrimitive();
        return primitive.isNumber() ? Integer.valueOf(primitive.getAsInt()) : color(primitive.getAsString());
    }

    /**
     * The colour a colormap picks for {@code env}, or {@code fallback} when a pixel is fully
     * transparent or an axis could not be evaluated.
     *
     * @param pixels row-major ARGB pixels, as {@code NativeImage.getPixel} returns them
     */
    public static int sample(Colormap colormap, int[] pixels, int width, int height, Env env, int fallback) {
        if (colormap == null || pixels == null || width <= 0 || height <= 0 || pixels.length < width * height) {
            return fallback;
        }
        if (env == null) return defaultColor(colormap, pixels, width, height);
        double x;
        double y;
        try {
            x = colormap.x.eval(env);
            y = colormap.y.eval(env);
        } catch (RuntimeException ignored) {
            return fallback;
        }
        if (!Double.isFinite(x) || !Double.isFinite(y)) return fallback;
        x = clamp01(x);
        y = clamp01(y);
        if (colormap.triangular) y *= x;
        int column;
        int row;
        if (colormap.rounds) {
            column = (int) Math.round((1.0D - x) * (width - 1));
            row = (int) Math.round((1.0D - y) * (height - 1));
        } else {
            column = (int) ((1.0D - x) * width);
            row = (int) ((1.0D - y) * height);
        }
        column = Math.max(0, Math.min(width - 1, column));
        row = Math.max(0, Math.min(height - 1, row));
        int color = pixels[row * width + column];
        return (color >>> 24) == 0 ? fallback : color;
    }

    /** The colour outside the world: the {@code default_color}, or the centre pixel of the texture. */
    public static int defaultColor(Colormap colormap, int[] pixels, int width, int height) {
        if (colormap != null && colormap.defaultColor != DEFAULT_COLOR) return colormap.defaultColor;
        if (pixels == null || width <= 0 || height <= 0 || pixels.length < width * height) return 0xFFFFFFFF;
        int center = pixels[(height / 2) * width + width / 2];
        return (center >>> 24) == 0 ? 0xFFFFFFFF : center;
    }

    // ------------------------------------------------------------------------------------------------
    // Sampler expressions.

    /** What an expression can read while a block or biome colour is sampled. */
    public interface Env {
        double x();
        double y();
        double z();
        /** Biome temperature, or NaN when the position has no biome context. */
        double temperature();
        /** Biome downfall, or NaN when the position has no biome context. */
        double downfall();
        /** A block state property's numeric value, or NaN when it is absent or not numeric. */
        double property(String name);

        /** Ticks since the world started; time-based pack colormaps read this. */
        default double gameTime() {
            return 0.0D;
        }

        /** Day time in ticks (0..23999); {@code DAY_TIME} in pack expressions. */
        default double dayTime() {
            return 0.0D;
        }

        /** Rain level 0..1, or 0 outside a world. */
        default double rain() {
            return 0.0D;
        }

        /** Sky light 0..15 at the sampled position. */
        default double skyLight() {
            return 15.0D;
        }

        /** The local player's position, which distance/height pack colormaps read. */
        default double playerX() {
            return x();
        }

        default double playerY() {
            return y();
        }

        default double playerZ() {
            return z();
        }

        /** Render distance in chunks. */
        default double renderDistance() {
            return 12.0D;
        }

        /** The biome id used by a colormap's {@code biome_id_mapper}, or null. */
        default String biomeId() {
            return null;
        }
    }

    /** A compiled sampler expression. */
    public static final class Expr {
        private final Node root;
        private final boolean biome;
        private final boolean position;
        private final boolean property;

        private Expr(Node root, boolean biome, boolean position, boolean property) {
            this.root = root;
            this.biome = biome;
            this.position = position;
            this.property = property;
        }

        public double eval(Env env) {
            return root.eval(env);
        }

        public boolean usesBiome() {
            return biome;
        }

        public boolean usesPosition() {
            return position;
        }

        public boolean usesProperty() {
            return property;
        }
    }

    /**
     * Compiles an axis expression. Supported: numbers, {@code + - * / % ^}, parentheses,
     * {@code o.x}, {@code o.y}, {@code o.z}, {@code o.temperature}, {@code o.downfall},
     * {@code o.blockStateValue('age')}, the bare samplers {@code temperature}, {@code downfall},
     * {@code zero}, {@code one}, {@code y_level}, and {@code sin cos tan abs floor ceil round sqrt
     * pow min max clamp lerp}.
     *
     * @throws IllegalArgumentException for anything else, including Polytone's noise and random
     *                                  functions, which this client cannot reproduce
     */
    public static Expr expr(String text) {
        if (text == null) throw new IllegalArgumentException("empty expression");
        ExpressionParser parser = new ExpressionParser(text);
        Node root = parser.parse();
        return new Expr(root, parser.biome, parser.position, parser.property);
    }

    private interface Node {
        double eval(Env env);
    }

    private record Constant(double value) implements Node {
        public double eval(Env env) {
            return value;
        }
    }

    private record Variable(int kind) implements Node {
        public double eval(Env env) {
            return switch (kind) {
                case 0 -> env.x();
                case 1 -> env.y();
                case 2 -> env.z();
                case 3 -> env.temperature();
                case 4 -> env.downfall();
                case 5 -> clamp01(env.y() / 128.0D);
                case 6 -> env.gameTime();
                case 7 -> env.dayTime();
                case 8 -> env.rain();
                case 9 -> env.skyLight();
                case 10 -> env.playerX();
                case 11 -> env.playerY();
                case 12 -> env.playerZ();
                case 13 -> env.renderDistance();
                case 14 -> env.x();
                case 15 -> env.y();
                case 16 -> env.z();
                default -> Double.NaN;
            };
        }
    }

    /** The column of a {@code biome_id_mapper}: 1 - index/(texture_size - 1). */
    private record BiomeId(Map<String, Double> ids, double textureSize) implements Node {
        public double eval(Env env) {
            String biome = env == null ? null : env.biomeId();
            if (biome == null) return 0.0D;
            double index = ids.getOrDefault(key(biome), 0.0D);
            return 1.0D - index / Math.max(1.0D, textureSize - 1.0D);
        }
    }

    private record StateValue(String name) implements Node {
        public double eval(Env env) {
            return env.property(name);
        }
    }

    private record Negate(Node value) implements Node {
        public double eval(Env env) {
            return -value.eval(env);
        }
    }

    private record Not(Node value) implements Node {
        public double eval(Env env) {
            return value.eval(env) == 0.0D ? 1.0D : 0.0D;
        }
    }

    private record Ternary(Node condition, Node yes, Node no) implements Node {
        public double eval(Env env) {
            return condition.eval(env) != 0.0D ? yes.eval(env) : no.eval(env);
        }
    }

    private record Binary(int op, Node left, Node right) implements Node {
        public double eval(Env env) {
            double a = left.eval(env);
            double b = right.eval(env);
            return switch (op) {
                case 0 -> a + b;
                case 1 -> a - b;
                case 2 -> a * b;
                case 3 -> a / b;
                case 4 -> a % b;
                case 5 -> Math.pow(a, b);
                case 6 -> a != 0.0D && b != 0.0D ? 1.0D : 0.0D;
                case 7 -> a != 0.0D || b != 0.0D ? 1.0D : 0.0D;
                case 8 -> a == b ? 1.0D : 0.0D;
                case 9 -> a != b ? 1.0D : 0.0D;
                case 10 -> a < b ? 1.0D : 0.0D;
                case 11 -> a <= b ? 1.0D : 0.0D;
                case 12 -> a > b ? 1.0D : 0.0D;
                default -> a >= b ? 1.0D : 0.0D;
            };
        }
    }

    private static final int SIN = 0;
    private static final int COS = 1;
    private static final int TAN = 2;
    private static final int ABS = 3;
    private static final int FLOOR = 4;
    private static final int CEIL = 5;
    private static final int ROUND = 6;
    private static final int SQRT = 7;
    private static final int POW = 8;
    private static final int MIN = 9;
    private static final int MAX = 10;
    private static final int CLAMP = 11;
    private static final int LERP = 12;
    private static final int NOISE = 13;

    private record Function(int op, Node[] args) implements Node {
        public double eval(Env env) {
            double a = args.length > 0 ? args[0].eval(env) : Double.NaN;
            return switch (op) {
                case SIN -> Math.sin(a);
                case COS -> Math.cos(a);
                case TAN -> Math.tan(a);
                case ABS -> Math.abs(a);
                case FLOOR -> Math.floor(a);
                case CEIL -> Math.ceil(a);
                case ROUND -> Math.rint(a);
                case SQRT -> Math.sqrt(a);
                case POW -> Math.pow(a, args[1].eval(env));
                case MIN -> {
                    double value = a;
                    for (int i = 1; i < args.length; i++) value = Math.min(value, args[i].eval(env));
                    yield value;
                }
                case MAX -> {
                    double value = a;
                    for (int i = 1; i < args.length; i++) value = Math.max(value, args[i].eval(env));
                    yield value;
                }
                case CLAMP -> clamp(a, args[1].eval(env), args[2].eval(env));
                case LERP -> a + (args[1].eval(env) - a) * args[2].eval(env);
                case NOISE -> noise(a, args.length > 1 ? args[1].eval(env) : 0.0D);
                default -> Double.NaN;
            };
        }
    }

    private static final class ExpressionParser {
        private final String text;
        private int at;
        boolean biome;
        boolean position;
        boolean property;

        ExpressionParser(String text) {
            this.text = text;
        }

        Node parse() {
            Node node = expression();
            skipSpace();
            if (at < text.length()) throw error("unexpected '" + text.charAt(at) + "'");
            return node;
        }

        private Node expression() {
            Node condition = or();
            skipSpace();
            if (take('?')) {
                Node yes = expression();
                skipSpace();
                if (!take(':')) throw error("missing ':' in a conditional");
                return new Ternary(condition, yes, expression());
            }
            return condition;
        }

        private Node or() {
            Node left = and();
            while (takeWord("||")) left = new Binary(7, left, and());
            return left;
        }

        private Node and() {
            Node left = equality();
            while (takeWord("&&")) left = new Binary(6, left, equality());
            return left;
        }

        private Node equality() {
            Node left = relational();
            while (true) {
                if (takeWord("==")) left = new Binary(8, left, relational());
                else if (takeWord("!=")) left = new Binary(9, left, relational());
                else return left;
            }
        }

        private Node relational() {
            Node left = sum();
            while (true) {
                if (takeWord(">=")) left = new Binary(13, left, sum());
                else if (takeWord("<=")) left = new Binary(11, left, sum());
                else if (takeWord(">")) left = new Binary(12, left, sum());
                else if (takeWord("<")) left = new Binary(10, left, sum());
                else return left;
            }
        }

        private Node sum() {
            Node left = term();
            while (true) {
                skipSpace();
                if (take('+')) left = new Binary(0, left, term());
                else if (take('-')) left = new Binary(1, left, term());
                else return left;
            }
        }

        private Node term() {
            Node left = unary();
            while (true) {
                skipSpace();
                if (take('*')) left = new Binary(2, left, unary());
                else if (take('/')) left = new Binary(3, left, unary());
                else if (take('%')) left = new Binary(4, left, unary());
                else if (implicitProduct()) left = new Binary(2, left, unary());
                else return left;
            }
        }

        private boolean implicitProduct() {
            skipSpace();
            if (at >= text.length()) return false;
            char c = text.charAt(at);
            return Character.isDigit(c) || c == '.' || c == '(';
        }

        private Node unary() {
            skipSpace();
            if (take('-')) return new Negate(unary());
            if (take('+')) return unary();
            if (take('!')) return new Not(unary());
            return power();
        }

        private Node power() {
            Node base = primary();
            skipSpace();
            if (take('^')) return new Binary(5, base, unary());
            return base;
        }

        private Node primary() {
            skipSpace();
            if (take('(')) {
                Node inner = expression();
                skipSpace();
                if (!take(')')) throw error("missing ')'");
                return inner;
            }
            if (at < text.length() && (Character.isDigit(text.charAt(at)) || text.charAt(at) == '.')) {
                return number();
            }
            String identifier = identifier();
            if (identifier.isEmpty()) throw error("expected a number or a variable");
            String name = identifier.toLowerCase(Locale.ROOT);
            skipSpace();
            if (take('(')) {
                return call(name);
            }
            return switch (name) {
                case "pi" -> new Constant(Math.PI);
                case "e" -> new Constant(Math.E);
                case "zero" -> new Constant(0.0D);
                case "one" -> new Constant(1.0D);
                case "true" -> new Constant(1.0D);
                case "false" -> new Constant(0.0D);
                case "o.x" -> positionVariable(0);
                case "o.y" -> positionVariable(1);
                case "o.z" -> positionVariable(2);
                case "o.temperature", "temperature", "o.temp", "temp" -> biomeVariable(3);
                case "o.downfall", "downfall", "o.humidity", "humidity" -> biomeVariable(4);
                case "y_level" -> positionVariable(5);
                case "time", "game_time", "gametime", "g.time" -> gameVariable(6);
                case "day_time", "daytime", "g.day_time", "g.daytime" -> gameVariable(7);
                case "rain", "g.rain" -> gameVariable(8);
                case "sky_light", "skylight", "g.sky_light", "g.skylight" -> gameVariable(9);
                case "player_x", "g.player_x" -> gameVariable(10);
                case "player_y", "g.player_y" -> gameVariable(11);
                case "player_z", "g.player_z" -> gameVariable(12);
                case "render_distance", "renderdistance", "g.render_distance" -> gameVariable(13);
                case "pos_x", "g.pos_x" -> gameVariable(14);
                case "pos_y", "g.pos_y" -> gameVariable(15);
                case "pos_z", "g.pos_z" -> gameVariable(16);
                default -> throw error("'" + identifier + "' is not supported");
            };
        }

        private Node biomeVariable(int kind) {
            biome = true;
            return new Variable(kind);
        }

        private Node positionVariable(int kind) {
            position = true;
            return new Variable(kind);
        }

        private Node gameVariable(int kind) {
            // These are world-global, not position-derived; samplers can still be cached by section.
            return new Variable(kind);
        }

        private Node call(String name) {
            if ("o.blockstatevalue".equals(name)) {
                String propertyName = string();
                skipSpace();
                if (!take(')')) throw error("missing ')' after blockStateValue");
                position = true;
                property = true;
                return new StateValue(propertyName);
            }
            int op = switch (name) {
                case "sin" -> SIN;
                case "cos" -> COS;
                case "tan" -> TAN;
                case "abs" -> ABS;
                case "floor" -> FLOOR;
                case "ceil" -> CEIL;
                case "round" -> ROUND;
                case "sqrt" -> SQRT;
                case "pow" -> POW;
                case "min" -> MIN;
                case "max" -> MAX;
                case "clamp" -> CLAMP;
                case "lerp" -> LERP;
                case "noise" -> NOISE;
                default -> throw error("'" + name + "' is not a supported function");
            };
            List<Node> args = new ArrayList<>();
            skipSpace();
            if (take(')')) throw error("'" + name + "' needs an argument");
            while (true) {
                args.add(expression());
                skipSpace();
                if (take(')')) break;
                if (!take(',')) throw error("expected ',' or ')' in " + name + "()");
            }
            int required = switch (op) {
                case POW -> 2;
                case CLAMP, LERP -> 3;
                case SQRT, ABS, FLOOR, CEIL, ROUND, SIN, COS, TAN -> 1;
                case NOISE -> -1;
                default -> -1;
            };
            if (required < 0 && args.isEmpty()) throw error(name + "() needs an argument");
            if (required > 0 && args.size() != required) {
                throw error(name + "() needs " + required + " argument(s)");
            }
            return new Function(op, args.toArray(new Node[0]));
        }

        private Node number() {
            int start = at;
            while (at < text.length() && Character.isDigit(text.charAt(at))) at++;
            if (at < text.length() && text.charAt(at) == '.') {
                at++;
                while (at < text.length() && Character.isDigit(text.charAt(at))) at++;
            }
            if (at < text.length() && (text.charAt(at) == 'e' || text.charAt(at) == 'E')) {
                int mark = at;
                at++;
                if (at < text.length() && (text.charAt(at) == '+' || text.charAt(at) == '-')) at++;
                int digits = at;
                while (at < text.length() && Character.isDigit(text.charAt(at))) at++;
                if (at == digits) at = mark;
            }
            try {
                return new Constant(Double.parseDouble(text.substring(start, at)));
            } catch (NumberFormatException ignored) {
                throw error("'" + text.substring(start, at) + "' is not a number");
            }
        }

        private String identifier() {
            int start = at;
            while (at < text.length()) {
                char c = text.charAt(at);
                boolean letter = (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == '_' || c == '.';
                if (!letter && !(at > start && Character.isDigit(c))) break;
                at++;
            }
            return text.substring(start, at);
        }

        private String string() {
            skipSpace();
            if (at >= text.length()) throw error("expected a quoted name");
            char quote = text.charAt(at);
            if (quote != '\'' && quote != '"') throw error("expected a quoted name");
            at++;
            StringBuilder out = new StringBuilder();
            while (at < text.length() && text.charAt(at) != quote) {
                char c = text.charAt(at++);
                if (c == '\\' && at < text.length()) c = text.charAt(at++);
                out.append(c);
            }
            if (at >= text.length()) throw error("missing closing quote");
            at++;
            return out.toString();
        }

        private boolean take(char c) {
            skipSpace();
            if (at < text.length() && text.charAt(at) == c) {
                at++;
                return true;
            }
            return false;
        }

        private boolean takeWord(String word) {
            skipSpace();
            if (!text.regionMatches(false, at, word, 0, word.length())) return false;
            at += word.length();
            return true;
        }

        private void skipSpace() {
            while (at < text.length() && Character.isWhitespace(text.charAt(at))) at++;
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " at character " + (at + 1) + " in \"" + text + "\"");
        }
    }

    // ------------------------------------------------------------------------------------------------
    // Block modifiers and compound colormaps.

    /** True when a colormap object is keyed by tint index ({@code "0"}, {@code "1"}, {@code "-1"}). */
    public static boolean compound(JsonObject json) {
        if (json == null || json.isEmpty()) return false;
        for (String key : json.keySet()) {
            if (tint(key) == null) return false;
        }
        return true;
    }

    /** The entries of a compound colormap, in file order. */
    public static Map<Integer, JsonElement> compoundEntries(JsonObject json) {
        Map<Integer, JsonElement> out = new LinkedHashMap<>();
        if (json == null) return out;
        for (Map.Entry<String, JsonElement> entry : json.entrySet()) {
            Integer tint = tint(entry.getKey());
            if (tint != null && entry.getValue() != null) out.put(tint, entry.getValue());
        }
        return out;
    }

    private static Integer tint(String key) {
        try {
            int value = Integer.parseInt(key.trim());
            return value >= -1 && value <= MAX_TINT_INDEX ? Integer.valueOf(value) : null;
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    /**
     * The {@code map_color} of a block modifier as a material name, or null. Accepts
     * {@code gold} and {@code minecraft:gold}.
     */
    public static String mapColorName(JsonObject json) {
        if (json == null) return null;
        JsonElement element = json.get("map_color");
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return null;
        String name = key(element.getAsString());
        int colon = name.indexOf(':');
        if (colon >= 0) name = name.substring(colon + 1);
        return materialId(name) >= 0 ? name : null;
    }

    /** The {@code biome_colors} entries of a colors file that this client can apply. */
    public static Map<String, JsonElement> biomeColors(JsonObject root) {
        Map<String, JsonElement> out = new LinkedHashMap<>();
        if (root == null) return out;
        JsonElement element = root.get("biome_colors");
        if (element == null || !element.isJsonObject()) return out;
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
            String name = key(entry.getKey());
            if (("grass".equals(name) || "foliage".equals(name) || "dry_foliage".equals(name) || "water".equals(name))
                && entry.getValue() != null) {
                out.put(name, entry.getValue());
            }
        }
        return out;
    }

    // ------------------------------------------------------------------------------------------------
    // Tiny PNG header reader: the full texture is decoded by the game, but its declared size is
    // checked first so a malformed or enormous colormap is refused before it costs memory.

    /** The width and height in a PNG's IHDR chunk, or null when the bytes are not a PNG. */
    public static int[] pngSize(byte[] data) {
        if (data == null || data.length < 24) return null;
        int[] signature = {0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A};
        for (int i = 0; i < signature.length; i++) {
            if ((data[i] & 0xFF) != signature[i]) return null;
        }
        int length = intAt(data, 8);
        if (length != 13 || data[12] != 'I' || data[13] != 'H' || data[14] != 'D' || data[15] != 'R') return null;
        int width = intAt(data, 16);
        int height = intAt(data, 20);
        if (width <= 0 || height <= 0 || width > MAX_TEXTURE_SIDE || height > MAX_TEXTURE_SIDE) return null;
        return new int[] {width, height};
    }

    private static int intAt(byte[] data, int offset) {
        return (data[offset] & 0xFF) << 24 | (data[offset + 1] & 0xFF) << 16
            | (data[offset + 2] & 0xFF) << 8 | (data[offset + 3] & 0xFF);
    }

    // ------------------------------------------------------------------------------------------------

    private static double clamp01(double value) {
        return Math.max(0.0D, Math.min(1.0D, value));
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }

    /** Deterministic 2-D value noise in 0..1, matching the particle interpreter's sampler. */
    private static double noise(double x, double y) {
        int x0 = (int) Math.floor(x);
        int y0 = (int) Math.floor(y);
        double fx = x - x0;
        double fy = y - y0;
        double sx = fx * fx * (3.0D - 2.0D * fx);
        double sy = fy * fy * (3.0D - 2.0D * fy);
        double a = hash(x0, y0);
        double b = hash(x0 + 1, y0);
        double c = hash(x0, y0 + 1);
        double d = hash(x0 + 1, y0 + 1);
        double top = a + (b - a) * sx;
        double bottom = c + (d - c) * sx;
        return top + (bottom - top) * sy;
    }

    private static double hash(int x, int y) {
        int h = x * 374761393 + y * 668265263;
        h = (h ^ (h >>> 13)) * 1274126177;
        h ^= h >>> 16;
        return (h & 0x7FFFFFFF) / (double) 0x7FFFFFFF;
    }

    /** A flat list of a JSON array's strings, used by callers that read the two top-level lists. */
    public static List<String> strings(JsonElement element) {
        if (element == null || !element.isJsonArray()) return List.of();
        JsonArray array = element.getAsJsonArray();
        List<String> out = new ArrayList<>(array.size());
        for (JsonElement entry : array) {
            if (entry != null && entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
                out.add(entry.getAsString());
            }
        }
        return out;
    }
}

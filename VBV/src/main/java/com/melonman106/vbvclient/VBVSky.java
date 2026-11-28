package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

/**
 * OptiFine / MCPatcher custom sky properties, kept free of game classes so a plain JVM can test it.
 *
 * <p>A pack puts one properties file per layer in
 * {@code assets/minecraft/optifine/sky/world0/sky<N>.properties} (the Overworld) or
 * {@code .../world1/...} (the End). The layer draws a skybox whose six cube faces are the 3x2 grid of
 * {@code source}; the keys supported here are {@code source}, {@code blend}, the four
 * {@code *Fade*} times, {@code rotate}, {@code speed}, {@code axis}, {@code days},
 * {@code daysLoop} and {@code weather}. {@code biomes}, {@code heights} and {@code transition}
 * are parsed by neither this class nor the renderer and are documented as unsupported.</p>
 *
 * <p>See {@code VBVCustomSky} for the game-side loader and {@code patch_custom_sky_hooks.py} for
 * where it is called. Behaviour follows OptiFine's published {@code sky.properties} documentation
 * and the Custom Sky page of OptiDocs; no OptiFine code was read.</p>
 */
public final class VBVSky {
    /** Ticks in a Minecraft day. */
    public static final int DAY = 24_000;
    /** Most layers a single world will load, so a malformed pack cannot allocate without bound. */
    public static final int MAX_LAYERS = 32;

    private VBVSky() {}

    public enum Blend {
        ADD,
        SUBTRACT,
        MULTIPLY,
        DODGE,
        BURN,
        SCREEN,
        REPLACE,
        OVERLAY,
        ALPHA;

        static Blend parse(String value) {
            String word = value.trim().toLowerCase(Locale.ROOT);
            for (Blend blend : values()) {
                if (blend.name().toLowerCase(Locale.ROOT).equals(word)) {
                    return blend;
                }
            }
            return null;
        }
    }

    /** The fade times of a layer, in ticks of the day ({@code 0} is 6:00, sunrise). */
    public static final class Fade {
        public final int startIn;
        public final int endIn;
        public final int startOut;
        public final int endOut;

        Fade(int startIn, int endIn, int startOut, int endOut) {
            this.startIn = startIn;
            this.endIn = endIn;
            this.startOut = startOut;
            this.endOut = endOut;
        }

        /** Brightness 0..1 at {@code dayTime}; each span may cross midnight. */
        public float brightness(long dayTime) {
            long now = since(dayTime, startIn);
            long in = since(endIn, startIn);
            long out = since(startOut, startIn);
            long end = since(endOut, startIn);
            if (end == 0) {
                // A fade out that ends where the fade in starts ends a whole day later, not at once.
                end = DAY;
            }
            if (in > 0 && now < in) {
                return now / (float) in;
            }
            if (now < out) {
                return 1.0F;
            }
            if (now < end) {
                return 1.0F - (now - out) / (float) (end - out);
            }
            return 0.0F;
        }

        private static long since(long time, int from) {
            return Math.floorMod(time - from, (long) DAY);
        }
    }

    /** One parsed layer. Immutable except for the renderer's texture handle, which lives elsewhere. */
    public static final class Layer {
        public final String source;
        public final Blend blend;
        public final Fade fade;
        public final boolean rotate;
        public final float speed;
        public final float axisX;
        public final float axisY;
        public final float axisZ;
        public final int daysLoop;
        /** Days the layer shows on, or {@code null} for every day. */
        public final BitSet days;
        public final boolean clear;
        public final boolean rain;
        public final boolean thunder;

        Layer(
            String source,
            Blend blend,
            Fade fade,
            boolean rotate,
            float speed,
            float axisX,
            float axisY,
            float axisZ,
            int daysLoop,
            BitSet days,
            boolean clear,
            boolean rain,
            boolean thunder
        ) {
            this.source = source;
            this.blend = blend;
            this.fade = fade;
            this.rotate = rotate;
            this.speed = speed;
            this.axisX = axisX;
            this.axisY = axisY;
            this.axisZ = axisZ;
            this.daysLoop = daysLoop;
            this.days = days;
            this.clear = clear;
            this.rain = rain;
            this.thunder = thunder;
        }

        /** Whether the day and weather allow the layer; its brightness still has to be above 0. */
        public boolean shows(long dayTime, boolean raining, boolean thundering) {
            boolean weather = thundering ? thunder : raining ? rain : clear;
            if (!weather) {
                return false;
            }
            if (days != null) {
                int day = (int) Math.floorMod(dayTime / DAY, (long) daysLoop);
                if (!days.get(day)) {
                    return false;
                }
            }
            return true;
        }

        /**
         * The fade brightness at {@code dayTime}. A {@code replace} layer is all or nothing: full
         * wherever its fade is above 0, because it overwrites what is under it instead of mixing.
         */
        public float brightness(long dayTime) {
            float brightness = fade == null ? 1.0F : fade.brightness(dayTime);
            if (blend == Blend.REPLACE) {
                return brightness > 0.0F ? 1.0F : 0.0F;
            }
            return brightness;
        }

        /**
         * How far the layer has turned around its axis, in turns (0..1), at {@code dayTime}.
         * Matches the sun's daily turn at {@code speed=1}: 0 at noon, a quarter turn at sunset.
         */
        public float turns(long dayTime) {
            long sinceNoon = dayTime - 6000L;
            return turns(dayTime, Math.floorMod(sinceNoon, (long) DAY) / (float) DAY);
        }

        /**
         * The same, with the sun's actual turn (vanilla's sun angle over 360 degrees, 0 at noon)
         * so a sky stays aligned with the sun in dimensions that move it differently.
         */
        public float turns(long dayTime, float sunTurns) {
            if (!rotate) {
                return 0.0F;
            }
            double dayCount = Math.floorDiv(dayTime - 6000L, (long) DAY);
            double wholeDays = dayCount * (double) speed % 1.0;
            if (wholeDays < 0.0) {
                wholeDays += 1.0;
            }
            double turns = (wholeDays + sunTurns * (double) speed) % 1.0;
            if (turns < 0.0) {
                turns += 1.0;
            }
            return (float) turns;
        }
    }

    /** Parses Java-properties style text: comments, blank lines and the first '=' separates key/value. */
    public static Map<String, String> properties(String text) {
        Map<String, String> out = new HashMap<>();
        if (text == null) {
            return out;
        }
        boolean first = true;
        for (String line : text.split("\\r?\\n", -1)) {
            if (first) {
                first = false;
                if (!line.isEmpty() && line.charAt(0) == '\uFEFF') {
                    line = line.substring(1);
                }
            }
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) {
                continue;
            }
            int eq = trimmed.indexOf('=');
            if (eq < 0) {
                continue;
            }
            String key = trimmed.substring(0, eq).trim();
            if (!key.isEmpty()) {
                out.put(key, trimmed.substring(eq + 1).trim());
            }
        }
        return out;
    }

    /** {@code hh:mm} as ticks of the day (6:00 is 0), or -1 when the value is not a valid time. */
    public static int time(String value) {
        if (value == null) {
            return -1;
        }
        String[] parts = value.trim().split(":", -1);
        if (parts.length != 2) {
            return -1;
        }
        try {
            int hour = Integer.parseInt(parts[0].trim());
            int minute = Integer.parseInt(parts[1].trim());
            if (hour < 0 || hour > 23 || minute < 0 || minute > 59) {
                return -1;
            }
            return Math.floorMod(hour * 1000 + minute * 1000 / 60 - 6000, DAY);
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    /**
     * Parses one layer. {@code dir} is the layer folder as a resource path
     * ({@code optifine/sky/world0}); {@code stem} is {@code sky1}. {@code exists} answers whether a
     * resolved {@code namespace:path} texture is in the pack. Returns {@code null} when the blend is
     * unknown or the source cannot be resolved.
     */
    public static Layer layer(String dir, String stem, Map<String, String> props, Predicate<String> exists) {
        Blend blend = Blend.ADD;
        String blendValue = props.get("blend");
        if (blendValue != null) {
            blend = Blend.parse(blendValue);
            if (blend == null) {
                return null;
            }
        }

        String source = source(dir, stem, props.get("source"), exists);
        if (source == null) {
            return null;
        }

        Fade fade = "false".equalsIgnoreCase(props.getOrDefault("fade", "true").trim()) ? null : fade(props);
        boolean rotate = !"false".equalsIgnoreCase(props.getOrDefault("rotate", "true").trim());
        float speed = parseFloat(props.get("speed"), 1.0F);
        if (!Float.isFinite(speed)) {
            speed = 1.0F;
        }
        float[] axis = axis(props.get("axis"));

        int daysLoop = 8;
        try {
            int parsed = Integer.parseInt(props.getOrDefault("daysLoop", "8").trim());
            if (parsed > 0 && parsed <= 4096) {
                daysLoop = parsed;
            }
        } catch (NumberFormatException ignored) {
            // default 8
        }
        BitSet days = days(props.get("days"), daysLoop);

        boolean clear = true;
        boolean rain = false;
        boolean thunder = false;
        String weather = props.get("weather");
        if (weather != null) {
            clear = false;
            for (String word : weather.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
                if (word.equals("clear")) {
                    clear = true;
                } else if (word.equals("rain")) {
                    rain = true;
                } else if (word.equals("thunder")) {
                    thunder = true;
                }
            }
            if (!clear && !rain && !thunder) {
                clear = true;
            }
        }

        return new Layer(source, blend, fade, rotate, speed, axis[0], axis[1], axis[2], daysLoop, days, clear, rain, thunder);
    }

    /**
     * Resolves {@code source} to a {@code namespace:path} texture the resource manager can open.
     * OptiFine's forms are supported: {@code ns:path}, {@code ~/path} (under {@code optifine/}),
     * {@code ./path} (next to the properties file) and a bare path (a texture path first, then
     * relative to {@code assets/minecraft}, then next to the properties file).
     */
    public static String source(String dir, String stem, String value, Predicate<String> exists) {
        if (value == null || value.trim().isEmpty()) {
            String path = "minecraft:" + dir + "/" + stem + ".png";
            return exists.test(path) ? path : null;
        }
        String raw = value.trim().replace('\\', '/');
        if (raw.startsWith("/")) {
            raw = raw.substring(1);
        }
        if (raw.isEmpty() || raw.contains("..")) {
            return null;
        }

        List<String> candidates = new ArrayList<>();
        if (raw.indexOf(':') >= 0) {
            String id = withPng(raw);
            if (!id.startsWith("minecraft:")) {
                candidates.add(id);
            } else {
                candidates.add(id);
                candidates.add("minecraft:textures/" + id.substring("minecraft:".length()));
            }
        } else if (raw.startsWith("~/")) {
            candidates.add("minecraft:optifine/" + withPng(raw.substring(2)));
        } else if (raw.startsWith("./")) {
            candidates.add("minecraft:" + dir + "/" + withPng(raw.substring(2)));
        } else {
            String file = withPng(raw);
            // OptiFine's documented order: relative to assets/minecraft, then the properties
            // folder. A bare path that packs used to put in textures/ is still accepted last.
            candidates.add("minecraft:" + file);
            candidates.add("minecraft:" + dir + "/" + file);
            candidates.add("minecraft:textures/" + file);
        }
        for (String candidate : candidates) {
            if (exists.test(candidate)) {
                return candidate;
            }
        }
        return null;
    }

    private static String withPng(String path) {
        return path.toLowerCase(Locale.ROOT).endsWith(".png") ? path : path + ".png";
    }

    private static Fade fade(Map<String, String> props) {
        int startIn = time(props.get("startFadeIn"));
        int endIn = time(props.get("endFadeIn"));
        int endOut = time(props.get("endFadeOut"));
        if (startIn < 0 || endIn < 0 || endOut < 0) {
            return null;
        }
        int startOut = time(props.get("startFadeOut"));
        if (startOut < 0) {
            startOut = Math.floorMod(endOut - Math.floorMod(endIn - startIn, DAY), DAY);
        }
        return new Fade(startIn, endIn, startOut, endOut);
    }

    private static float parseFloat(String value, float fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            return Float.parseFloat(value.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static float[] axis(String value) {
        float[] fallback = {0.0F, 0.0F, 1.0F};
        if (value == null) {
            return fallback;
        }
        String[] parts = value.trim().split("\\s+");
        if (parts.length != 3) {
            return fallback;
        }
        float x;
        float y;
        float z;
        try {
            x = Float.parseFloat(parts[0]);
            y = Float.parseFloat(parts[1]);
            z = Float.parseFloat(parts[2]);
        } catch (NumberFormatException e) {
            return fallback;
        }
        float length = (float) Math.sqrt(x * x + y * y + z * z);
        if (!Float.isFinite(length) || length < 1.0E-6F) {
            return fallback;
        }
        return new float[]{x / length, y / length, z / length};
    }

    private static BitSet days(String value, int loop) {
        if (value == null || value.trim().isEmpty()) {
            return null;
        }
        BitSet out = new BitSet(loop);
        for (String token : value.trim().split("\\s+")) {
            int dash = token.indexOf('-');
            try {
                if (dash < 0) {
                    int day = Integer.parseInt(token);
                    if (day >= 0 && day < loop) {
                        out.set(day);
                    }
                } else {
                    int from = Integer.parseInt(token.substring(0, dash));
                    int to = Integer.parseInt(token.substring(dash + 1));
                    if (from >= 0 && to >= from && from < loop) {
                        out.set(from, Math.min(to, loop - 1) + 1);
                    }
                }
            } catch (NumberFormatException ignored) {
                // ignore the malformed range, keep the others
            }
        }
        return out.isEmpty() ? null : out;
    }
}

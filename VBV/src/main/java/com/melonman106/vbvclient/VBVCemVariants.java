package com.melonman106.vbvclient;

import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.TreeMap;

/**
 * OptiFine's randomized CEM models and random entity textures, as described by
 * {@code <entity>.properties}.
 *
 * <p>The properties file is the same rule language as OptiFine's Random Entities:
 * {@code models.N} / {@code textures.N} (and the legacy {@code skins.N}) select one of the
 * numbered {@code <entity>N.jem} models or {@code <entity>N.png} textures, while
 * {@code name.N}, {@code biomes.N}, {@code heights.N} and {@code health.N} decide which rule
 * applies. Rules are tried in order and the first match wins. Within a rule the pick is stable for
 * one entity, so a mob keeps its variant while it is on screen.</p>
 *
 * <p>This class has no game imports so the parser can be checked on a plain JVM. The world side
 * ({@code VBVCem}) turns an entity into a {@link Subject} and applies the result. Conditions this
 * port cannot test ({@code nbt.N}, {@code blocks.N}, {@code colors.N}, {@code moonPhase.N},
 * {@code dayTime.N}, {@code weather.N}, {@code sizes.N}) never match rather than matching
 * everything: a bed or boat variant can never be shown on the wrong entity.</p>
 */
final class VBVCemVariants {
    static final int MAX_RULES = 256;
    static final int MAX_INDICES = 64;
    static final int MAX_PROPERTIES_BYTES = 1_048_576;

    private VBVCemVariants() {}

    /** The entity facts the rules can test. Kept tiny so it can be built from a render state. */
    static final class Subject {
        String name = "";
        String biome = "";
        String profession = "";
        double y;
        float health = 20.0F;
        boolean baby;
        boolean hasBaby;
        long seed;

        Subject seed(long value) {
            seed = value;
            return this;
        }
    }

    /** One numbered rule. A rule with no model list still constrains the texture (and vice versa). */
    static final class Rule {
        int index;
        int[] models = new int[0];
        int[] textures = new int[0];
        int[] weights = new int[0];
        String name;
        List<String> biomes = new ArrayList<>();
        boolean biomesInverted;
        List<double[]> heights = new ArrayList<>();
        List<double[]> health = new ArrayList<>();
        List<String> professions = new ArrayList<>();
        Boolean baby;
        double legacyMinHeight = -Double.MAX_VALUE;
        double legacyMaxHeight = Double.MAX_VALUE;
        /** A condition this client cannot evaluate; the rule never matches. */
        String unsupported;

        boolean matches(Subject subject) {
            if (unsupported != null) return false;
            if (name != null && !nameMatches(name, subject.name)) return false;
            if (!biomes.isEmpty()) {
                boolean found = false;
                for (String biome : biomes) {
                    if (shortBiome(biome).equals(shortBiome(subject.biome))) {
                        found = true;
                        break;
                    }
                }
                if (found == biomesInverted) return false;
            }
            if (!heights.isEmpty() && !inRanges(heights, subject.y)) return false;
            if (subject.y < legacyMinHeight || subject.y > legacyMaxHeight) return false;
            if (!health.isEmpty() && !inRanges(health, subject.health)) return false;
            if (baby != null) {
                if (!subject.hasBaby || subject.baby != baby) return false;
            }
            if (!professions.isEmpty()) {
                boolean found = false;
                for (String profession : professions) {
                    if (shortId(profession).equals(shortId(subject.profession))) {
                        found = true;
                        break;
                    }
                }
                if (!found) return false;
            }
            return true;
        }
    }

    /** All rules of one {@code <entity>.properties} file. */
    static final class Set {
        final List<Rule> rules = new ArrayList<>();
        /** True when a properties file existed, even if it had no usable rule. */
        boolean explicit;
        String source = "";
        String note;

        /** The rule number (1-based) that matches, or 0 when none does. */
        int ruleIndex(Subject subject) {
            for (Rule rule : rules) {
                if (rule.matches(subject)) return rule.index;
            }
            return 0;
        }

        /**
         * A 1-based model index in {@code 1..available}, or 1 when no rule applies. Without a
         * properties file OptiFine picks an alternative model from the entity id; with one, an
         * unmatched entity keeps model 1.
         */
        int modelIndex(Subject subject, int available) {
            int count = Math.max(1, Math.min(MAX_INDICES, available));
            for (Rule rule : rules) {
                if (!rule.matches(subject)) continue;
                return pick(rule.models, rule.weights, count, subject.seed, 0x51ED);
            }
            if (!explicit && count > 1) {
                return 1 + Math.floorMod(mix(subject.seed, 0x51ED), count);
            }
            return 1;
        }

        /** A 1-based texture index in {@code 1..available}, or 1 when no rule applies. */
        int textureIndex(Subject subject, int available) {
            int count = Math.max(1, Math.min(MAX_INDICES, available));
            for (Rule rule : rules) {
                if (!rule.matches(subject)) continue;
                return pick(rule.textures, rule.weights, count, subject.seed, 0x7E57);
            }
            if (!explicit && count > 1) {
                return 1 + Math.floorMod(mix(subject.seed, 0x7E57), count);
            }
            return 1;
        }

        boolean hasModels() {
            for (Rule rule : rules) if (rule.models.length > 0) return true;
            return false;
        }

        boolean hasTextures() {
            for (Rule rule : rules) if (rule.textures.length > 0) return true;
            return false;
        }
    }

    /**
     * Reads a properties file. Malformed lines are ignored by {@link Properties}; the result is
     * always non-null and bounded by {@link #MAX_RULES} rules.
     */
    static Set parse(String source, String text) {
        Set set = new Set();
        set.source = source == null ? "" : source;
        if (text == null) return set;
        if (text.length() > MAX_PROPERTIES_BYTES) {
            set.note = "properties file is larger than 1 MiB; only the first rules were read";
            text = text.substring(0, MAX_PROPERTIES_BYTES);
        }
        Properties properties = new Properties();
        try {
            properties.load(new StringReader(text));
        } catch (Exception error) {
            set.note = "properties file could not be parsed: " + error.getMessage();
            return set;
        }
        set.explicit = true;
        TreeMap<Integer, Rule> byIndex = new TreeMap<>();
        for (String key : properties.stringPropertyNames()) {
            String[] parts = key.split("\\.", 3);
            if (parts.length < 2) continue;
            int index;
            try {
                index = Integer.parseInt(parts[1]);
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (index < 1 || index > MAX_RULES) continue;
            String name = parts[0].toLowerCase(Locale.ROOT);
            Rule rule = byIndex.computeIfAbsent(index, n -> {
                Rule created = new Rule();
                created.index = n;
                return created;
            });
            String value = properties.getProperty(key, "").trim();
            switch (name) {
                case "models" -> rule.models = ints(value);
                case "textures", "skins" -> rule.textures = ints(value);
                case "weights" -> rule.weights = ints(value);
                case "name" -> rule.name = value;
                case "biomes" -> setBiomes(rule, value);
                case "heights" -> {
                    rule.heights = ranges(value);
                    if (rule.heights.isEmpty() && !value.isEmpty()) {
                        rule.unsupported = "height condition could not be read";
                    }
                }
                case "health" -> {
                    if (value.indexOf('%') >= 0) {
                        rule.unsupported = "percentage health conditions are not evaluated by this client";
                    } else {
                        rule.health = ranges(value);
                        if (rule.health.isEmpty() && !value.isEmpty()) {
                            rule.unsupported = "health condition could not be read";
                        }
                    }
                }
                case "professions" -> rule.professions = professions(rule, value);
                case "baby" -> rule.baby = booleanValue(value);
                case "minheight" -> rule.legacyMinHeight = number(value, -Double.MAX_VALUE);
                case "maxheight" -> rule.legacyMaxHeight = number(value, Double.MAX_VALUE);
                case "nbt", "blocks", "colors", "collarcolors", "moonphase",
                     "daytime", "weather", "sizes" -> rule.unsupported = name + " conditions are not read by this client";
                default -> rule.unsupported = "unknown condition " + name;
            }
        }
        for (Rule rule : byIndex.values()) {
            if (rule.models.length == 0 && rule.textures.length == 0) continue;
            set.rules.add(rule);
            if (set.rules.size() >= MAX_RULES) break;
        }
        if (set.rules.isEmpty()) set.note = "no usable model or texture rule";
        return set;
    }

    private static void setBiomes(Rule rule, String value) {
        List<String> words = words(value);
        if (!words.isEmpty() && words.get(0).startsWith("!")) {
            rule.biomesInverted = true;
            words.set(0, words.get(0).substring(1));
        }
        for (String biome : words) {
            if (!biome.isEmpty()) rule.biomes.add(biome);
        }
    }

    /** Integer lists, including OptiFine's {@code 1-4 6 8 15-20} ranges. */
    private static int[] ints(String value) {
        if (value == null || value.isBlank()) return new int[0];
        List<Integer> out = new ArrayList<>();
        String[] parts = value.trim().split("[\\s,]+");
        for (String part : parts) {
            if (part.isEmpty() || out.size() >= MAX_INDICES) continue;
            int dash = part.indexOf('-', 1);
            try {
                if (dash > 0) {
                    int first = Integer.parseInt(part.substring(0, dash));
                    int last = Integer.parseInt(part.substring(dash + 1));
                    if (first > last) {
                        int swap = first;
                        first = last;
                        last = swap;
                    }
                    for (int number = first; number <= last && out.size() < MAX_INDICES; number++) {
                        if (number >= 1) out.add(number);
                    }
                } else {
                    int number = Integer.parseInt(part);
                    if (number >= 1) out.add(number);
                }
            } catch (NumberFormatException ignored) {
                // A malformed index is skipped, never guessed.
            }
        }
        int[] result = new int[out.size()];
        for (int i = 0; i < result.length; i++) result[i] = out.get(i);
        return result;
    }

    private static Boolean booleanValue(String value) {
        if (value == null) return null;
        String text = value.trim().toLowerCase(Locale.ROOT);
        if (text.equals("true") || text.equals("yes") || text.equals("1")) return Boolean.TRUE;
        if (text.equals("false") || text.equals("no") || text.equals("0")) return Boolean.FALSE;
        return null;
    }

    private static double number(String value, double fallback) {
        try {
            return Double.parseDouble(value.trim());
        } catch (RuntimeException ignored) {
            return fallback;
        }
    }

    /** Profession lists are space-separated; a {@code :levels} suffix is not evaluated. */
    private static List<String> professions(Rule rule, String value) {
        List<String> out = new ArrayList<>();
        if (value == null) return out;
        for (String token : value.trim().split("\\s+")) {
            if (token.isEmpty() || out.size() >= MAX_INDICES) continue;
            int colon = token.indexOf(':');
            if (colon >= 0) {
                rule.unsupported = "profession levels are not evaluated by this client";
                token = token.substring(0, colon);
            }
            if (!token.isEmpty()) out.add(token);
        }
        return out;
    }

    private static List<String> words(String value) {
        List<String> out = new ArrayList<>();
        if (value == null) return out;
        for (String word : value.trim().split("[\\s,]+")) {
            if (!word.isEmpty() && out.size() < MAX_INDICES) out.add(word);
        }
        return out;
    }

    /** OptiFine height syntax: {@code 1}, {@code 2-4}, {@code (-3)-64}, {@code -3-64}. */
    private static List<double[]> ranges(String value) {
        List<double[]> out = new ArrayList<>();
        if (value == null) return out;
        for (String token : value.trim().split("[\\s,]+")) {
            if (token.isEmpty()) continue;
            String text = token.trim();
            boolean open = text.startsWith("(");
            if (open) text = text.substring(1);
            int close = text.indexOf(')');
            if (open && close >= 0) text = text.substring(0, close) + text.substring(close + 1);
            int split = -1;
            for (int i = 1; i < text.length(); i++) {
                if (text.charAt(i) != '-') continue;
                if (text.charAt(i - 1) == '-' || text.charAt(i - 1) == 'e' || text.charAt(i - 1) == 'E') continue;
                split = i;
                break;
            }
            try {
                double min;
                double max;
                if (split > 0) {
                    min = Double.parseDouble(text.substring(0, split));
                    String right = text.substring(split + 1);
                    max = right.isEmpty() ? Double.MAX_VALUE : Double.parseDouble(right);
                } else {
                    min = Double.parseDouble(text);
                    max = min;
                }
                if (Double.isFinite(min) && (Double.isFinite(max) || max == Double.MAX_VALUE)) {
                    out.add(new double[] {Math.min(min, max), Math.max(min, max)});
                }
            } catch (NumberFormatException ignored) {
                // Malformed range: the rule cannot be evaluated and will not match.
            }
        }
        return out;
    }

    /** OptiFine writes vanilla biomes and professions without the {@code minecraft:} prefix. */
    private static String shortBiome(String biome) {
        return shortId(biome);
    }

    private static String shortId(String value) {
        if (value == null) return "";
        String text = value.trim();
        return text.startsWith("minecraft:") ? text.substring("minecraft:".length()) : text;
    }

    private static boolean inRanges(List<double[]> ranges, double value) {
        for (double[] range : ranges) {
            if (value >= range[0] && value <= range[1]) return true;
        }
        return false;
    }

    /** Exact match, {@code !} negation, {@code pattern:}/{@code ipattern:} with * and ?. */
    static boolean nameMatches(String matcher, String name) {
        if (matcher == null) return true;
        String text = matcher.trim();
        boolean negate = false;
        if (text.startsWith("!")) {
            negate = true;
            text = text.substring(1);
        }
        boolean ignoreCase = false;
        if (text.startsWith("pattern:")) {
            text = text.substring("pattern:".length());
        } else if (text.startsWith("ipattern:")) {
            text = text.substring("ipattern:".length());
            ignoreCase = true;
        } else if (text.startsWith("regex:")) {
            text = text.substring("regex:".length());
            try {
                boolean found = java.util.regex.Pattern.compile(text).matcher(name == null ? "" : name).matches();
                return found != negate;
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        String value = name == null ? "" : name;
        boolean found = glob(text, value, ignoreCase);
        return found != negate;
    }

    private static boolean glob(String pattern, String value, boolean ignoreCase) {
        StringBuilder regex = new StringBuilder();
        for (int i = 0; i < pattern.length(); i++) {
            char c = pattern.charAt(i);
            if (c == '*') regex.append(".*");
            else if (c == '?') regex.append('.');
            else regex.append(java.util.regex.Pattern.quote(String.valueOf(c)));
        }
        try {
            int flags = ignoreCase ? java.util.regex.Pattern.CASE_INSENSITIVE : 0;
            return java.util.regex.Pattern.compile(regex.toString(), flags).matcher(value).matches();
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private static int pick(int[] list, int[] weights, int count, long seed, int salt) {
        if (list.length == 0) return 1;
        int total = 0;
        for (int i = 0; i < list.length; i++) {
            int weight = i < weights.length && weights[i] > 0 ? weights[i] : 1;
            total += weight;
        }
        int roll = Math.floorMod(mix(seed, salt), Math.max(1, total));
        for (int i = 0; i < list.length; i++) {
            int weight = i < weights.length && weights[i] > 0 ? weights[i] : 1;
            if (roll < weight) {
                return Math.max(1, Math.min(count, list[i]));
            }
            roll -= weight;
        }
        return Math.max(1, Math.min(count, list[list.length - 1]));
    }

    /** SplitMix64 finalizer; stable across JVM versions and sessions. */
    private static int mix(long value, int salt) {
        long z = value + 0x9E3779B97F4A7C15L * (salt + 1L);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return (int) (z ^ (z >>> 31));
    }
}

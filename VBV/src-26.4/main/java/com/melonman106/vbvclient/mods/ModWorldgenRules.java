package com.melonman106.vbvclient.mods;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;

/**
 * The parts of a mod's {@code worldgen.json} that the game hook needs, kept free of game classes so a plain-JVM test
 * can check them.
 *
 * <p>{@link ModWorldgen#place} reports only the block and its position. The hook still has to know which biomes that
 * block may appear in and which blocks it may replace, so this class folds the ore rules into one entry per block id.
 * A second rule for the same block shares its lists with the first one instead of overriding it.</p>
 */
public final class ModWorldgenRules {
    /** What one block id needs. An empty list means "any". */
    public record Rule(List<String> biomes, List<String> replace) {}

    private ModWorldgenRules() {}

    /** One rule per block id, in the order the file lists the ores. */
    public static Map<String, Rule> byBlock(ModWorldgen.Def def) {
        Map<String, Rule> out = new LinkedHashMap<>();
        if (def == null) return Collections.emptyMap();
        for (ModWorldgen.Ore ore : def.ores()) {
            Rule old = out.get(ore.block());
            List<String> biomes = merge(old == null ? List.of() : old.biomes(), ore.biomes());
            List<String> replace = merge(old == null ? List.of() : old.replace(), ore.replace());
            out.put(ore.block(), new Rule(biomes, replace));
        }
        return Collections.unmodifiableMap(out);
    }

    /**
     * True when {@code id} is allowed by {@code entries}: an empty list allows everything, a plain entry matches the id,
     * and a {@code #tag} entry is handed to {@code tagTest} without the leading {@code #}. A tag test that throws is
     * treated as "no match" for that entry.
     */
    public static boolean matches(List<String> entries, String id, Predicate<String> tagTest) {
        if (entries == null || entries.isEmpty()) return true;
        for (String entry : entries) {
            if (entry == null || entry.isEmpty()) continue;
            if (entry.charAt(0) == '#') {
                try {
                    if (tagTest != null && tagTest.test(entry.substring(1))) return true;
                } catch (RuntimeException ignored) {
                    // An unreadable tag cannot match; the other entries still can.
                }
            } else if (entry.equals(id)) {
                return true;
            }
        }
        return false;
    }

    /** The lists joined, with the first list's order kept and no duplicates. Never null. */
    private static List<String> merge(List<String> first, List<String> second) {
        List<String> out = new ArrayList<>();
        for (String value : first) if (value != null && !out.contains(value)) out.add(value);
        for (String value : second) if (value != null && !out.contains(value)) out.add(value);
        return List.copyOf(out);
    }
}

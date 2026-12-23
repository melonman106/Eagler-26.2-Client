package com.melonman106.vbvclient.rpo;

import java.util.Locale;

/**
 * The text of an option on screen. A pack may translate its options with language keys (the Respackopts convention:
 * {@code rpo.<id>} for the pack, {@code rpo.<id>.<option>} for an option, {@code .tooltip} after it for a hover text,
 * {@code rpo.<id>.<option>.<choice>} for a choice); the screens look those up. When a pack has no translation, this
 * turns the option's own name into something readable: {@code alternativePickaxe} becomes "Alternative pickaxe".
 *
 * <p>Plain Java, no game classes, so the rules are covered by the plain-JVM tests.</p>
 */
public final class RpoLabels {
    private RpoLabels() {}

    public static String packKey(String packId) {
        return "rpo." + packId;
    }

    /** Key for an option; {@code path} is the dotted path through its categories, e.g. {@code someCategory.someOption}. */
    public static String labelKey(String packId, String path) {
        return "rpo." + packId + "." + path;
    }

    public static String tooltipKey(String packId, String path) {
        return labelKey(packId, path) + ".tooltip";
    }

    public static String valueKey(String packId, String path, String choice) {
        return labelKey(packId, path) + "." + choice;
    }

    /** Splits a name at underscores, dashes and capital letters, and writes it as a sentence. Acronyms keep their capitals. */
    public static String prettify(String name) {
        if (name == null || name.isEmpty()) return "";
        StringBuilder spaced = new StringBuilder();
        int n = name.length();
        for (int i = 0; i < n; i++) {
            char c = name.charAt(i);
            if (c == '_' || c == '-' || c == '.') {
                spaced.append(' ');
                continue;
            }
            if (Character.isUpperCase(c) && i > 0) {
                char p = name.charAt(i - 1);
                boolean afterLowerOrDigit = Character.isLowerCase(p) || Character.isDigit(p);
                boolean endOfAcronym = Character.isUpperCase(p) && i + 1 < n && Character.isLowerCase(name.charAt(i + 1));
                if (afterLowerOrDigit || endOfAcronym) spaced.append(' ');
            }
            spaced.append(c);
        }
        StringBuilder out = new StringBuilder();
        boolean first = true;
        for (String word : spaced.toString().trim().split(" +")) {
            if (word.isEmpty()) continue;
            if (!first) out.append(' ');
            boolean acronym = word.length() > 1 && word.equals(word.toUpperCase(Locale.ROOT)) && word.chars().anyMatch(Character::isLetter);
            String shown = acronym ? word : word.toLowerCase(Locale.ROOT);
            if (first) shown = Character.toUpperCase(shown.charAt(0)) + shown.substring(1);
            out.append(shown);
            first = false;
        }
        return out.length() == 0 ? name : out.toString();
    }

    /** " (1 to 7)" for an option with both bounds, otherwise an empty text. */
    public static String rangeNote(RpoConfig.Entry entry) {
        if (entry.min() == null || entry.max() == null) return "";
        return " (" + RpoScript.number(entry.min()) + " to " + RpoScript.number(entry.max()) + ")";
    }
}

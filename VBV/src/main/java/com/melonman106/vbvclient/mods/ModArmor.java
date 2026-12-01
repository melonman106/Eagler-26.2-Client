package com.melonman106.vbvclient.mods;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The optional {@code armor} object of an item in {@code items.json}: what turns a plain item into a helmet, chestplate,
 * leggings or boots with armor points and toughness.
 *
 * <pre>{@code
 * { "id": "ruby_chestplate", "durability": 592, "repair_with": "ruby_tools:ruby",
 *   "armor": { "slot": "chestplate", "defense": 8, "toughness": 2, "knockback_resistance": 0.1,
 *              "texture": "ruby" } }
 * }</pre>
 *
 * <p>No game classes are used here, so a plain-JVM test can read the file.</p>
 */
public final class ModArmor {
    public static final List<String> SLOTS = List.of("helmet", "chestplate", "leggings", "boots");
    public static final int MAX_DEFENSE = 30;
    public static final double MAX_TOUGHNESS = 20.0;
    public static final List<String> EQUIP_SOUNDS = List.of("leather", "chain", "iron", "gold", "diamond", "netherite", "turtle");

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> KNOWN = Set.of("slot", "defense", "toughness", "knockback_resistance", "texture", "equip_sound");

    /**
     * One armor piece. {@code texture} is the equipment-asset name (the file the game's armor model reads), which the
     * asset generator writes for a mod that does not ship its own.
     */
    public record Def(String slot, int defense, double toughness, double knockbackResistance, String texture,
                      String equipSound) {
        /** The vanilla sound a piece of this slot uses when it is put on. */
        public String soundId() {
            String suffix = equipSound == null ? "iron" : equipSound;
            return "minecraft:item.armor.equip_" + ("chain".equals(suffix) ? "chain" : suffix);
        }
    }

    private ModArmor() {}

    /** Reads one item's {@code armor} object; returns null and fills {@code problems} when it is not usable. */
    static Def parse(String modId, JsonObject object, String where, List<String> problems, List<String> warnings) {
        for (String key : object.keySet()) {
            if (!KNOWN.contains(key)) warnings.add(where + ": unknown armor field \"" + key + "\" is ignored.");
        }
        String slot = text(object, "slot", where, problems);
        if (slot == null) return null;
        slot = slot.toLowerCase(Locale.ROOT);
        if (!SLOTS.contains(slot)) {
            problems.add(where + ": armor.slot must be one of " + String.join(", ", SLOTS) + ".");
            return null;
        }
        int defense = integer(object, "defense", where, defaultDefense(slot), 0, MAX_DEFENSE, problems);
        Double toughness = number(object, "toughness", where, 0, MAX_TOUGHNESS, problems);
        Double knockback = number(object, "knockback_resistance", where, 0, 1, problems);
        String equipSound = text(object, "equip_sound", where, problems);
        if (equipSound != null) {
            equipSound = equipSound.toLowerCase(Locale.ROOT);
            if (equipSound.startsWith("minecraft:item.armor.equip_")) equipSound = equipSound.substring("minecraft:item.armor.equip_".length());
            if (!EQUIP_SOUNDS.contains(equipSound)) {
                problems.add(where + ": armor.equip_sound must be one of " + String.join(", ", EQUIP_SOUNDS) + ".");
                return null;
            }
        }
        String texture = text(object, "texture", where, problems);
        if (texture == null) texture = modId + "_" + slot;
        texture = texture.toLowerCase(Locale.ROOT);
        if (!LOCATION.matcher(texture).matches()) {
            problems.add(where + ": armor.texture must be a name such as ruby (the equipment asset the model uses).");
            return null;
        }
        return new Def(slot, defense, toughness == null ? 0.0 : toughness, knockback == null ? 0.0 : knockback,
            texture, equipSound);
    }

    /** Iron-level armor points per slot, so a mod that only says {@code "slot"} still gets something usable. */
    static int defaultDefense(String slot) {
        switch (slot) {
            case "helmet": return 2;
            case "chestplate": return 6;
            case "leggings": return 5;
            default: return 2;
        }
    }

    private static String text(JsonObject object, String key, String where, List<String> problems) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) {
            if (key.equals("slot")) problems.add(where + ": armor.slot is required.");
            return null;
        }
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
            problems.add(where + ": armor." + key + " must be text.");
            return null;
        }
        return element.getAsString().trim();
    }

    private static Double number(JsonObject object, String key, String where, double min, double max, List<String> problems) {
        JsonElement element = object.get(key);
        if (element == null || element.isJsonNull()) return null;
        if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) {
            problems.add(where + ": armor." + key + " must be a number.");
            return null;
        }
        double value = element.getAsDouble();
        if (Double.isNaN(value) || value < min || value > max) {
            problems.add(where + ": armor." + key + " must be between " + min + " and " + max + ".");
            return null;
        }
        return value;
    }

    private static int integer(JsonObject object, String key, String where, int fallback, int min, int max, List<String> problems) {
        Double value = number(object, key, where, min, max, problems);
        if (value == null) return fallback;
        if (value != Math.rint(value)) {
            problems.add(where + ": armor." + key + " must be a whole number.");
            return fallback;
        }
        return value.intValue();
    }
}

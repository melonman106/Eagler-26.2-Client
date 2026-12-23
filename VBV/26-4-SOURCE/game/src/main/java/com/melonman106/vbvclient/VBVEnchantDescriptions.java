package com.melonman106.vbvclient;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Predicate;

import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/**
 * Enchantment Descriptions, rebuilt natively.
 *
 * <p>The description of an enchantment is a normal language key:
 * {@code enchantment.<namespace>.<id>.desc}. The keys {@code .description} and {@code .info} are
 * also read, and each of them can have a {@code .<level>} variant. The keys ship in
 * {@code assets/vbvclient/lang/en_us.json}, so a resource pack can replace them like any other
 * text. A custom enchantment from an imported mod gets its description from the same key or from
 * the key of its own name.</p>
 *
 * <p>The current {@link ItemStack} is set by a hook in {@code ItemStack.addDetailsToTooltip}, so
 * "only on books" and "only in the enchanting table" can be checked. The description is added by
 * a hook in {@code ItemEnchantments.addToTooltip}, right below each enchantment name.</p>
 */
public final class VBVEnchantDescriptions {
    public static boolean enabled = true;
    public static boolean onlyOnBooks = false;
    public static boolean onlyInEnchantingTable = false;
    public static boolean requireShift = false;
    public static boolean showHint = true;

    private static final String[] KEY_TYPES = {"desc", "description", "info"};
    /** Set while the game builds one item's tooltip; empty outside that call. */
    private static ItemStack currentStack = ItemStack.EMPTY;
    /**
     * The client sets these checks in {@code VBVClient.init}. Keeping the client screen and
     * keyboard lookups out of this class means the common item-tooltip code does not pull
     * Minecraft client classes into the server build.
     */
    private static Predicate<ItemStack> displayGate;
    private static BooleanSupplier shiftDown;

    private VBVEnchantDescriptions() {}

    public static void loadSettings(boolean active, boolean books, boolean table,
                                    boolean shift, boolean hint) {
        enabled = active;
        onlyOnBooks = books;
        onlyInEnchantingTable = table;
        requireShift = shift;
        showHint = hint;
    }

    /** Installed by the client half; the server never registers a client screen or keyboard. */
    public static void setClientChecks(Predicate<ItemStack> gate, BooleanSupplier shift) {
        displayGate = gate;
        shiftDown = shift;
    }

    /** Called from the patched {@code ItemStack.addDetailsToTooltip} before the enchantment lines. */
    public static void setCurrentStack(ItemStack stack) {
        currentStack = stack == null ? ItemStack.EMPTY : stack;
    }

    /** Called from the patched {@code ItemStack.addDetailsToTooltip} after the enchantment lines. */
    public static void clearCurrentStack() {
        currentStack = ItemStack.EMPTY;
    }

    /**
     * Adds the description of one enchantment below its name. The caller is the patched
     * {@code ItemEnchantments.addToTooltip}, so this runs for carried items and for books alike.
     */
    public static void appendDescription(Holder<Enchantment> enchantment, int level,
                                         Consumer<Component> lines) {
        if (enchantment == null || lines == null || !canDisplay() || !keybindMet()) {
            return;
        }
        String key = descriptionKey(enchantment, level);
        if (key != null) {
            lines.accept(Component.translatable(key).withStyle(ChatFormatting.DARK_GRAY));
        }
    }

    /**
     * Adds the "hold Shift" hint at the end of the tooltip. The hint is only for an item that has
     * enchantments, and only while the descriptions are hidden behind the key.
     */
    public static void appendHint(ItemStack stack, List<Component> lines) {
        if (!enabled || !showHint || !requireShift || keybindMet()) {
            return;
        }
        if (stack == null || lines == null || !hasEnchantments(stack)
                || !displayGateAllows(stack)) {
            return;
        }
        lines.add(Component.translatable("enchdesc.activate.message")
            .withStyle(ChatFormatting.DARK_GRAY));
    }

    private static boolean canDisplay() {
        return enabled && hasEnchantments(currentStack) && displayGateAllows(currentStack);
    }

    /** The same book/table gate as the descriptions, so a hidden description never shows a hint. */
    private static boolean displayGateAllows(ItemStack stack) {
        if (displayGate != null) {
            return displayGate.test(stack);
        }
        // No client gate means the server is building a tooltip; the text is still safe to add.
        return !onlyOnBooks && !onlyInEnchantingTable;
    }

    private static boolean keybindMet() {
        return !requireShift || (shiftDown != null && shiftDown.getAsBoolean());
    }

    private static boolean hasEnchantments(ItemStack stack) {
        ItemEnchantments carried = stack.get(DataComponents.ENCHANTMENTS);
        ItemEnchantments stored = stack.get(DataComponents.STORED_ENCHANTMENTS);
        return carried != null && !carried.isEmpty() || stored != null && !stored.isEmpty();
    }

    /**
     * Finds the description key for an enchantment. The id key is tried first, then the key of
     * the enchantment's own name, so a datapack enchantment needs no extra work.
     */
    private static String descriptionKey(Holder<Enchantment> enchantment, int level) {
        ResourceKey<Enchantment> resourceKey = enchantment.unwrapKey().orElse(null);
        if (resourceKey != null) {
            Identifier id = resourceKey.identifier();
            String key = findKey("enchantment." + id.getNamespace() + "." + id.getPath() + ".", level);
            if (key != null) {
                return key;
            }
        }
        Component name = enchantment.value().description();
        if (name.getContents() instanceof TranslatableContents translatable) {
            return findKey(translatable.getKey() + ".", level);
        }
        return null;
    }

    private static String findKey(String base, int level) {
        Language language = Language.getInstance();
        for (String type : KEY_TYPES) {
            String key = base + type;
            if (language.has(key)) {
                return key;
            }
            String leveled = key + "." + level;
            if (language.has(leveled)) {
                return leveled;
            }
        }
        return null;
    }

}

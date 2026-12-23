package com.melonman106.vbvclient.mods;

import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;

/**
 * Chooses the model a stack is drawn with. Called from {@code ItemModelResolver.appendItemLayers}; a mod's
 * {@code models.json} rules are checked in mod load order and the first matching rule wins. A stack with no matching
 * rule keeps the model it already had.
 */
public final class ModModelHooks {
    private ModModelHooks() {}

    public static Identifier override(final ItemStack stack, final Identifier fallback) {
        if (fallback == null || stack.isEmpty()) return fallback;
        Identifier itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (itemId == null) return fallback;
        String id = itemId.toString();
        Component customName = stack.get(DataComponents.CUSTOM_NAME);
        String name = customName == null ? null : customName.getString();
        double damage = 0.0;
        if (stack.isDamageableItem() && stack.getMaxDamage() > 0) {
            damage = (double) stack.getDamageValue() / (double) stack.getMaxDamage();
        }
        for (ModPackage pkg : ModBootstrap.loaded()) {
            for (ModModels.Rule rule : pkg.models) {
                if (!rule.matches(id, name, damage)) continue;
                try {
                    return Identifier.parse(rule.model());
                } catch (RuntimeException ignored) {
                    // A validated rule cannot get here; skip it rather than breaking the item's rendering.
                }
            }
        }
        return fallback;
    }
}

package com.melonman106.vbvclient;

import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.resources.Identifier;

import java.util.HashMap;
import java.util.Map;

/**
 * 1:1 port of Better Advancements {@code betteradvancements.common.advancements.BetterDisplayInfoRegistry}
 * (way2muchnoise/BetterAdvancements). Upstream's common code only ever reads from the registry
 * (the file-loading helper is private and never called), so on the web client every advancement
 * gets the default display information.
 */
public class BetterDisplayInfoRegistry {
    private final Map<Identifier, BetterDisplayInfo> registry;

    public BetterDisplayInfoRegistry(AdvancementNode advancementNode) {
        registry = new HashMap<>();
    }

    public BetterDisplayInfo get(AdvancementHolder advancementHolder) {
        return registry.getOrDefault(advancementHolder.id(), new BetterDisplayInfo(advancementHolder));
    }
}

package com.melonman106.vbvclient.mods;

import com.google.gson.JsonElement;
import com.google.gson.JsonParseException;
import com.mojang.serialization.JsonOps;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderOwner;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.item.crafting.Recipe;
import net.minecraft.world.item.crafting.RecipeHolder;
import net.minecraft.world.item.crafting.RecipeMap;

/**
 * Adds the recipes in imported mods' content.json to the recipe map the game builds from the recipe registry.
 * The base registry lookup is wrapped so the extra entries appear as ordinary keyed recipe holders.
 */
public final class ModRecipes {
    private ModRecipes() {}

    /** A keyed recipe holder for a mod recipe; RecipeMap.create reads only the key and the value. */
    private static final class BoundRecipeReference extends Holder.Reference<Recipe<?>> {
        BoundRecipeReference(HolderOwner<Recipe<?>> owner, ResourceKey<Recipe<?>> key, Recipe<?> value) {
            super(Type.STAND_ALONE, owner, key, value);
        }
    }

    public static RecipeMap augment(RecipeMap loaded, HolderLookup.Provider registries) {
        List<RecipeHolder<?>> extras = new ArrayList<>();
        for (ModPackage pkg : ModBootstrap.loaded()) {
            if (pkg.content == null || pkg.content.recipes.isEmpty()) continue;
            for (int index = 0; index < pkg.content.recipes.size(); index++) {
                JsonElement json = pkg.content.recipes.get(index);
                try {
                    Recipe<?> recipe = (Recipe<?>)Recipe.CODEC
                        .parse(registries.createSerializationContext(JsonOps.INSTANCE), json)
                        .getOrThrow(JsonParseException::new);
                    ResourceKey<Recipe<?>> key = ResourceKey.create(Registries.RECIPE,
                        Identifier.fromNamespaceAndPath(pkg.manifest.id, "imported_" + index));
                    extras.add(new RecipeHolder<>(key, recipe));
                } catch (Throwable t) {
                    System.err.println("[VBV mods] " + pkg.manifest.id + " recipe " + (index + 1) + " was ignored: " + t);
                }
            }
        }
        if (extras.isEmpty()) return loaded;
        HolderLookup.RegistryLookup<Recipe<?>> base = registries.lookupOrThrow(Registries.RECIPE);
        return RecipeMap.create(withExtras(base, extras));
    }

    private static HolderLookup.RegistryLookup<Recipe<?>> withExtras(
            HolderLookup.RegistryLookup<Recipe<?>> base, List<RecipeHolder<?>> extras) {
        HolderOwner<Recipe<?>> owner = new HolderOwner<>() {};
        Map<ResourceKey<Recipe<?>>, Holder.Reference<Recipe<?>>> added = new LinkedHashMap<>();
        for (RecipeHolder<?> extra : extras) {
            added.put(extra.id(), new BoundRecipeReference(owner, extra.id(), extra.value()));
        }
        return new HolderLookup.RegistryLookup.Delegate<Recipe<?>>() {
            @Override
            public HolderLookup.RegistryLookup<Recipe<?>> parent() {
                return base;
            }

            @Override
            public Optional<Holder.Reference<Recipe<?>>> get(ResourceKey<Recipe<?>> id) {
                Holder.Reference<Recipe<?>> own = added.get(id);
                return own != null ? Optional.of(own) : base.get(id);
            }

            @Override
            public Stream<Holder.Reference<Recipe<?>>> listElements() {
                return Stream.concat(base.listElements(), added.values().stream());
            }
        };
    }
}

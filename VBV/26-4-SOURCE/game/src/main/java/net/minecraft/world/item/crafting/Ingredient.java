package net.minecraft.world.item.crafting;

import com.mojang.serialization.Codec;
import java.util.Arrays;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.stream.Stream;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.registries.codec.HolderSetCodec;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.util.ExtraCodecs;
import net.minecraft.world.entity.player.StackedContents;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ItemStackTemplate;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.display.SlotDisplay;
import net.minecraft.world.level.ItemLike;

public final class Ingredient implements Predicate<ItemStack>, StackedContents.IngredientInfo<Holder<Item>> {
   public static final Ingredient EMPTY = new Ingredient(HolderSet.empty(), true);
   public static final StreamCodec<RegistryFriendlyByteBuf, Ingredient> CONTENTS_STREAM_CODEC = ByteBufCodecs.holderSet(Registries.ITEM)
      .map(Ingredient::fromNetwork, i -> i.values);
   public static final StreamCodec<RegistryFriendlyByteBuf, Optional<Ingredient>> OPTIONAL_CONTENTS_STREAM_CODEC = ByteBufCodecs.holderSet(Registries.ITEM)
      .map(
         Ingredient::optionalFromNetwork,
         ingredient -> ingredient.<HolderSet<Item>>map(i -> i.values).orElse(HolderSet.empty())
      );
   public static final Codec<HolderSet<Item>> NON_AIR_HOLDER_SET_CODEC = HolderSetCodec.create(Registries.ITEM, Item.CODEC, false);
   public static final Codec<Ingredient> CODEC = ExtraCodecs.nonEmptyHolderSet(NON_AIR_HOLDER_SET_CODEC).xmap(Ingredient::new, i -> i.values);
   private final HolderSet<Item> values;

   private Ingredient(final HolderSet<Item> values) {
      this(values, false);
   }

   private Ingredient(final HolderSet<Item> values, final boolean allowEmpty) {
      values.unwrap().ifRight(directValues -> {
         if (directValues.isEmpty() && !allowEmpty) {
            throw new UnsupportedOperationException("Ingredients can't be empty");
         }

         if (directValues.contains(Items.AIR.builtInRegistryHolder())) {
            throw new UnsupportedOperationException("Ingredient can't contain air");
         }
      });
      this.values = values;
   }

   private static Ingredient fromNetwork(final HolderSet<Item> values) {
      return normalizeNetworkValues(values).orElseThrow(() -> new UnsupportedOperationException("Ingredients can't be empty"));
   }

   private static Optional<Ingredient> optionalFromNetwork(final HolderSet<Item> values) {
      return normalizeNetworkValues(values).filter(ingredient -> ingredient != EMPTY);
   }

   private static Optional<Ingredient> normalizeNetworkValues(final HolderSet<Item> values) {
      return values.unwrap().map(
         tag -> Optional.of(new Ingredient(values)),
         directValues -> {
            if (directValues.isEmpty()) {
               return Optional.empty();
            }

            boolean hasAir = directValues.contains(Items.AIR.builtInRegistryHolder());
            if (!hasAir) {
               return Optional.of(new Ingredient(values));
            }

            if (directValues.stream().allMatch(item -> item.is(Items.AIR.builtInRegistryHolder()))) {
               return Optional.of(EMPTY);
            }

            return Optional.of(new Ingredient(values));
         }
      );
   }

   public static boolean testOptionalIngredient(final Optional<Ingredient> ingredient, final ItemStack stack) {
      return ingredient.<Boolean>map(value -> value.test(stack)).orElseGet(stack::isEmpty);
   }

   @Deprecated
   public Stream<Holder<Item>> items() {
      return this.values.stream();
   }

   public boolean isEmpty() {
      return this.values.size() == 0;
   }

   public boolean test(final ItemStack input) {
      return input.is(this.values);
   }

   public boolean acceptsItem(final Holder<Item> item) {
      return this.values.contains(item);
   }

   @Override
   public boolean equals(final Object o) {
      return o instanceof Ingredient other ? Objects.equals(this.values, other.values) : false;
   }

   @Override
   public int hashCode() {
      return Objects.hashCode(this.values);
   }

   public static Ingredient of(final ItemLike itemLike) {
      return new Ingredient(HolderSet.direct(itemLike.asItem().builtInRegistryHolder()));
   }

   public static Ingredient of(final ItemLike... items) {
      return of(Arrays.stream(items));
   }

   public static Ingredient of(final Holder<Item> item) {
      return new Ingredient(HolderSet.direct(item));
   }

   @SafeVarargs
   public static Ingredient of(final Holder<Item>... items) {
      return new Ingredient(HolderSet.direct(items));
   }

   public static Ingredient of(final Stream<? extends ItemLike> items) {
      return new Ingredient(HolderSet.direct(items.map(e -> e.asItem().builtInRegistryHolder()).toList()));
   }

   public static Ingredient of(final HolderSet<Item> tag) {
      return new Ingredient(tag);
   }

   public SlotDisplay display() {
      return new SlotDisplay.TagSlotDisplay(this.values);
   }

   public static SlotDisplay optionalIngredientToDisplay(final Optional<Ingredient> ingredient) {
      return ingredient.map(Ingredient::display).orElse(SlotDisplay.Empty.INSTANCE);
   }

   private static SlotDisplay displayForSingleItem(final Holder<Item> item) {
      SlotDisplay inputDisplay = new SlotDisplay.ItemSlotDisplay(item);
      ItemStackTemplate remainderStack = item.value().getCraftingRemainder();
      if (remainderStack != null) {
         SlotDisplay remainderDisplay = new SlotDisplay.ItemStackSlotDisplay(remainderStack);
         return new SlotDisplay.WithRemainder(inputDisplay, remainderDisplay);
      } else {
         return inputDisplay;
      }
   }

   public Optional<Holder<Item>> getSingleItem() {
      return this.values.size() != 1 ? Optional.empty() : Optional.of(this.values.get(0));
   }
}

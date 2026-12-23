package net.minecraft.client.renderer.item;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.ItemOwner;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.jspecify.annotations.Nullable;

public class ItemModelResolver {
   private final ModelManager modelManager;

   public ItemModelResolver(final ModelManager modelManager) {
      this.modelManager = modelManager;
   }

   private ClientItem.Properties getItemProperties(final Identifier modelId) {
      return this.modelManager.getItemProperties(modelId);
   }

   private ItemModel getItemModel(final Identifier modelId) {
      return this.modelManager.getItemModel(modelId);
   }

   public void updateForLiving(final ItemStackRenderState output, final ItemStack item, final ItemDisplayContext displayContext, final LivingEntity entity) {
      this.updateForTopItem(output, item, displayContext, entity.level(), entity, entity.getId() + displayContext.ordinal());
   }

   public void updateForNonLiving(final ItemStackRenderState output, final ItemStack item, final ItemDisplayContext displayContext, final Entity entity) {
      this.updateForTopItem(output, item, displayContext, entity.level(), entity, entity.getId());
   }

   public void updateForTopItem(
      final ItemStackRenderState output,
      final ItemStack item,
      final ItemDisplayContext displayContext,
      final @Nullable Level level,
      final @Nullable ItemOwner owner,
      final int seed
   ) {
      output.clear();
      if (!item.isEmpty()) {
         output.displayContext = displayContext;
         this.appendItemLayers(output, item, displayContext, level, owner, seed);
      }
   }

   public void appendItemLayers(
      final ItemStackRenderState output,
      final ItemStack item,
      final ItemDisplayContext displayContext,
      final @Nullable Level level,
      final @Nullable ItemOwner owner,
      final int seed
   ) {
      Identifier modelId = item.get(DataComponents.ITEM_MODEL);
      // VBV_MODS_HOOK: item-model-overrides
      modelId = com.melonman106.vbvclient.mods.ModModelHooks.override(item, modelId);
      if (modelId != null) {
         // VBV_CIT: an OptiFine CIT model rule can replace the item model for this stack.
         modelId = com.melonman106.vbvclient.VBVCit.modelOverride(item, modelId, displayContext, level, owner);
         output.setOversizedInGui(this.getItemProperties(modelId).oversizedInGui());
         this.getItemModel(modelId).update(output, item, this, displayContext, level instanceof ClientLevel clientLevel ? clientLevel : null, owner, seed);
         // VBV_CIT: a CIT texture rule replaces the sprites the baked model just produced.
         com.melonman106.vbvclient.VBVCit.applyTexture(output, item, displayContext, level, owner);
      }
   }

   public boolean shouldPlaySwapAnimation(final ItemStack stack) {
      Identifier modelId = stack.get(DataComponents.ITEM_MODEL);
      return modelId == null ? true : this.getItemProperties(modelId).handAnimationOnSwap();
   }

   public float swapAnimationScale(final ItemStack stack) {
      Identifier modelId = stack.get(DataComponents.ITEM_MODEL);
      return modelId == null ? 1.0F : this.getItemProperties(modelId).swapAnimationScale();
   }
}

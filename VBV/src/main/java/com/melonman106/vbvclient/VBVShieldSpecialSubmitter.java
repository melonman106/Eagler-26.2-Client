package com.melonman106.vbvclient;

import com.mojang.blaze3d.vertex.PoseStack;
import java.util.Objects;
import net.minecraft.client.model.object.equipment.ShieldModel;
import net.minecraft.client.renderer.SubmitNodeCollector;
import net.minecraft.client.renderer.blockentity.BannerRenderer;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.client.resources.model.sprite.SpriteGetter;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.core.component.DataComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Unit;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.level.block.entity.BannerPatternLayers;

/** Submits the shield model with the current ShieldStatus tint and optional greyscale texture. */
final class VBVShieldSpecialSubmitter {
    private final ShieldModel model;
    private final SpriteGetter sprites;

    VBVShieldSpecialSubmitter(ShieldModel model, SpriteGetter sprites) {
        this.model = model;
        this.sprites = sprites;
    }

    void submit(ItemDisplayContext context, DataComponentMap components, PoseStack poseStack,
                SubmitNodeCollector submitNodeCollector, int lightCoords, int overlayCoords, boolean hasFoil) {
        VBVShieldStatus.checkDisplayContext(context);
        Player user = VBVShieldStatus.getFocusedPlayer();
        int color = VBVShieldStatus.getColor(user);
        Identifier sheet = VBVShieldStatus.grayscaleTexture
            ? VBVShieldStatus.grayscale(VBVShieldStatus.SHIELD_TEXTURE)
            : VBVShieldStatus.SHIELD_TEXTURE;
        BannerPatternLayers patterns = components != null
            ? components.getOrDefault(DataComponents.BANNER_PATTERNS, BannerPatternLayers.EMPTY)
            : BannerPatternLayers.EMPTY;
        DyeColor baseColor = components != null ? components.get(DataComponents.BASE_COLOR) : null;
        boolean hasPatterns = !patterns.layers().isEmpty() || baseColor != null;
        submitNodeCollector.submitModel(this.model, Unit.INSTANCE, poseStack, RenderTypes.entityTranslucent(sheet),
            lightCoords, overlayCoords, color, null, 0, null);
        if (hasPatterns) {
            BannerRenderer.submitPatterns(this.sprites, poseStack, submitNodeCollector, lightCoords, overlayCoords,
                this.model, Unit.INSTANCE, false, Objects.requireNonNullElse(baseColor, DyeColor.WHITE), patterns, null);
        }
        if (hasFoil) {
            submitNodeCollector.order(patterns.layers().size() + 1)
                .submitModel(this.model, Unit.INSTANCE, poseStack, RenderTypes.entityGlint(),
                    lightCoords, overlayCoords, -1, null, 0, null);
        }
    }
}

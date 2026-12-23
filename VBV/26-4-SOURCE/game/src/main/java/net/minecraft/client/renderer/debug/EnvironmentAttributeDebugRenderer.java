package net.minecraft.client.renderer.debug;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.debug.DebugEntryEnvironmentAttribute;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.core.BlockPos;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.gizmos.TextGizmo;
import net.minecraft.util.ARGB;
import net.minecraft.util.debug.DebugValueAccess;
import net.minecraft.world.attribute.EnvironmentAttribute;
import net.minecraft.world.attribute.SpatialAttributeInterpolator;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3fc;
import org.joml.Vector4fc;
import org.jspecify.annotations.Nullable;

public class EnvironmentAttributeDebugRenderer implements DebugRenderer.SimpleDebugRenderer {
   private static final int HEATMAP_RADIUS = 16;
   private static final float HEATMAP_CELL_HEIGHT = 0.0625F;
   private static final float HEATMAP_OPACITY = 0.25F;
   private final Minecraft minecraft;
   private @Nullable Level cachedLevel;
   private @Nullable EnvironmentAttribute<?> cachedAttribute;
   private @Nullable BlockPos cachedCenter;
   private long cachedGameTime = Long.MIN_VALUE;
   private List<EnvironmentAttributeDebugRenderer.HeatmapSample> cachedSamples = List.of();

   public EnvironmentAttributeDebugRenderer(final Minecraft minecraft) {
      this.minecraft = minecraft;
   }

   @Override
   public void emitGizmos(
      final double camX, final double camY, final double camZ, final DebugValueAccess debugValues, final Frustum frustum, final float partialTicks
   ) {
      Level level = this.minecraft.level;
      if (level != null && !this.minecraft.showOnlyReducedInfo()) {
         EnvironmentAttribute<?> attribute = DebugEntryEnvironmentAttribute.getAttribute();
         if (attribute != null) {
            this.renderGizmoHeatmap(level, attribute, BlockPos.containing(camX, camY, camZ).below());
         }
      } else {
         this.forgetCaches();
      }
   }

   private void renderGizmoHeatmap(final Level level, final EnvironmentAttribute<?> attribute, final BlockPos center) {
      for (EnvironmentAttributeDebugRenderer.HeatmapSample sample : this.heatmapSamples(level, attribute, center)) {
         BlockPos pos = sample.pos();
         if (!attribute.isSyncable() && this.minecraft.getSingleplayerServer() == null) {
            Gizmos.billboardText("!", new Vec3(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5), TextGizmo.Style.whiteAndCentered());
         } else {
            Gizmos.cuboid(
               new AABB(pos.getX() + 0.05, pos.getY() + 0.05, pos.getZ() + 0.05, pos.getX() + 0.95, pos.getY() + 0.05 + 0.0625, pos.getZ() + 0.95),
               GizmoStyle.fill(sample.color())
            );
         }
      }
   }

   private List<EnvironmentAttributeDebugRenderer.HeatmapSample> heatmapSamples(
      final Level level, final EnvironmentAttribute<?> attribute, final BlockPos center
   ) {
      long gameTime = level.getGameTime();
      if (this.cachedLevel == level && this.cachedAttribute == attribute && center.equals(this.cachedCenter) && this.cachedGameTime == gameTime) {
         return this.cachedSamples;
      }

      SpatialAttributeInterpolator biomeInterpolator = attribute.isSpatiallyInterpolated() ? new SpatialAttributeInterpolator() : null;
      List<EnvironmentAttributeDebugRenderer.HeatmapSample> samples = new ArrayList<>();

      for (BlockPos cursor : BlockPos.betweenClosed(center.offset(-16, 0, -16), center.offset(16, 0, 16))) {
         BlockPos pos = cursor.immutable();
         if (biomeInterpolator != null) {
            biomeInterpolator.sampleBiomes(level, Vec3.atCenterOf(pos));
         }

         Object value = sampleValue(level, attribute, pos, biomeInterpolator);
         samples.add(new EnvironmentAttributeDebugRenderer.HeatmapSample(pos, ARGB.multiplyAlpha(colorFromValue(value), 0.25F)));
      }

      this.cachedLevel = level;
      this.cachedAttribute = attribute;
      this.cachedCenter = center;
      this.cachedGameTime = gameTime;
      this.cachedSamples = List.copyOf(samples);
      return this.cachedSamples;
   }

   private void forgetCaches() {
      this.cachedLevel = null;
      this.cachedAttribute = null;
      this.cachedCenter = null;
      this.cachedGameTime = Long.MIN_VALUE;
      this.cachedSamples = List.of();
   }

   private static <Value> Value sampleValue(
      final Level level, final EnvironmentAttribute<Value> attribute, final BlockPos pos, final @Nullable SpatialAttributeInterpolator biomeInterpolator
   ) {
      return biomeInterpolator == null
         ? level.environmentAttributes().getValue(attribute, pos)
         : level.environmentAttributes().getValue(attribute, Vec3.atCenterOf(pos), biomeInterpolator);
   }

   private static int colorFromValue(final Object value) {
      if (value instanceof org.joml.Vector3fc v3) {
         return net.minecraft.util.ARGB.colorFromVector3f(v3);
      } else if (value instanceof org.joml.Vector4fc v4) {
         return net.minecraft.util.ARGB.colorFromVector4f(v4);
      } else if (value instanceof Boolean b) {
         return b ? -16711936 : -65536;
      } else if (value instanceof Number || value instanceof List) {
         return -8355712;
      } else {
         float f = (String.valueOf(value).hashCode() & 65535) / 65535.0F;
         return net.minecraft.util.Mth.hsvToArgb(f, 0.65F, 1.0F, 255);
      }
   }

   private record HeatmapSample(BlockPos pos, int color) {
   }
}

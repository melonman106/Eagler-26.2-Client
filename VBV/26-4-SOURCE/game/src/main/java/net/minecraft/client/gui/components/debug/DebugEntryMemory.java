package net.minecraft.client.gui.components.debug;

import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.chunk.LevelChunk;
import org.jspecify.annotations.Nullable;

public class DebugEntryMemory implements DebugScreenEntry {
   private final DebugEntryMemory.AllocationRateCalculator allocationRateCalculator = new DebugEntryMemory.AllocationRateCalculator();

   @Override
   public void display(
      final DebugScreenDisplayer displayer,
      final @Nullable Level serverOrClientLevel,
      final @Nullable LevelChunk clientChunk,
      final @Nullable LevelChunk serverChunk
   ) {
      long max;
      long total;
      long used;
      var webHeapStats = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.webHeapStats;
      if (webHeapStats != null) {
         long[] webStats = webHeapStats.get();
         used = webStats != null && webStats.length >= 3 ? webStats[0] : 0L;
         total = webStats != null && webStats.length >= 3 ? webStats[1] : 0L;
         max = webStats != null && webStats.length >= 3 ? webStats[2] : 0L;
      } else {
         max = Runtime.getRuntime().maxMemory();
         total = Runtime.getRuntime().totalMemory();
         long free = Runtime.getRuntime().freeMemory();
         used = total - free;
      }

      if (max <= 0L) {
         max = 1L;
      }
      if (webHeapStats != null) {
         java.util.ArrayList<String> lines = new java.util.ArrayList<>();
         boolean heapAvailable = used > 0L && total > 0L && max > 0L;
         if (heapAvailable) {
            lines.add(String.format(
               Locale.ROOT, "Heap: %03d/%03dMiB (%2d%%)", bytesToMebibytes(used), bytesToMebibytes(max), used * 100L / max
            ));
            lines.add(String.format(
               Locale.ROOT, "Heap growth: %03dMiB/s", bytesToMebibytes(this.allocationRateCalculator.bytesAllocatedPerSecond(used))
            ));
         } else {
            lines.add("Heap: unavailable in this browser");
         }
         var clientAllocationStats = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.webClientAllocationStats;
         if (clientAllocationStats != null) {
            long[] stats = clientAllocationStats.get();
            if (stats != null && stats.length >= 5) {
               lines.add(String.format(
                  Locale.ROOT, "Tracked: %03dMiB live/%03dMiB peak (%d)", bytesToMebibytes(stats[0]), bytesToMebibytes(stats[1]), stats[2]
               ));
            }
         }
         var rendererStats = net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.webRendererMemoryStats;
         if (rendererStats != null) {
            long[] stats = rendererStats.get();
            if (stats != null && stats.length >= 5) {
               lines.add(String.format(
                  Locale.ROOT, "Terrain GPU: %03d/%03dMiB (%d allocs)", bytesToMebibytes(stats[0]), bytesToMebibytes(stats[1]), stats[3]
               ));
            }
         }
         displayer.addToGroup(DebugGroups.MEMORY, lines);
         return;
      }
      final long fUsed = used;
      final long fTotal = total;
      final long fMax = max;
      displayer.addFactToGroup(
         DebugGroups.MEMORY,
         "Used",
         fact -> fact.formattedValue("%2d", fUsed * 100L / fMax)
            .text("% ")
            .formattedValue("%03d", bytesToMebibytes(fUsed))
            .text("/")
            .formattedValue("%03d", bytesToMebibytes(fMax))
            .text("MiB")
      );
      displayer.addFactToGroup(
         DebugGroups.MEMORY,
         "Alloc rate",
         fact -> fact.formattedValue("%03d", bytesToMebibytes(this.allocationRateCalculator.bytesAllocatedPerSecond(fUsed))).text("MiB/s")
      );
      displayer.addFactToGroup(
         DebugGroups.MEMORY,
         "Allocated",
         fact -> fact.formattedValue("%2d", fTotal * 100L / fMax).text("% ").formattedValue("%03d", bytesToMebibytes(fTotal)).text("MiB")
      );
   }

   private static long bytesToMebibytes(final long used) {
      return used / 1024L / 1024L;
   }

   @Override
   public boolean isAllowed(final boolean reducedDebugInfo) {
      return true;
   }

   private static class AllocationRateCalculator {
      private static final int UPDATE_INTERVAL_MS = 500;
      private static final List<GarbageCollectorMXBean> GC_MBEANS = ManagementFactory.getGarbageCollectorMXBeans();
      private long lastTime = 0L;
      private long lastHeapUsage = -1L;
      private long lastGcCounts = -1L;
      private long lastRate = 0L;

      private long bytesAllocatedPerSecond(final long currentHeapUsage) {
         long time = System.currentTimeMillis();
         if (time - this.lastTime < 500L) {
            return this.lastRate;
         }

         long gcCounts = gcCounts();
         if (this.lastTime != 0L && gcCounts == this.lastGcCounts) {
            double multiplier = (double)TimeUnit.SECONDS.toMillis(1L) / (time - this.lastTime);
            long delta = currentHeapUsage - this.lastHeapUsage;
            this.lastRate = Math.max(0L, Math.round(delta * multiplier));
         }

         this.lastTime = time;
         this.lastHeapUsage = currentHeapUsage;
         this.lastGcCounts = gcCounts;
         return this.lastRate;
      }

      private static long gcCounts() {
         long total = 0L;

         for (GarbageCollectorMXBean gcBean : GC_MBEANS) {
            total += gcBean.getCollectionCount();
         }

         return total;
      }
   }
}

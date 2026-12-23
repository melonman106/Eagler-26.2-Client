package net.minecraft.client.gui.components;

import com.mojang.blaze3d.audio.ListenerTransform;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.client.sounds.SoundManager;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;
import net.minecraft.world.phys.Vec3;
import org.jspecify.annotations.Nullable;

public class SubtitleOverlay implements SoundEventListener, Renderable {
   private static final int LOOPING_DISPLAY_FULL_BRIGHTNESS_TIME = 500;
   private static final long DISPLAY_TIME = 3000L;
   private final Minecraft minecraft;
   private final List<SubtitleOverlay.Subtitle> subtitles = new ArrayList<>();
   private boolean isListening;
   private final List<SubtitleOverlay.Subtitle> audibleSubtitles = new ArrayList<>();

   public SubtitleOverlay(final Minecraft minecraft) {
      this.minecraft = minecraft;
   }

   @Override
   public void extractRenderState(final GuiGraphicsExtractor graphics) {
      SoundManager soundManager = this.minecraft.getSoundManager();
      if (!this.isListening && this.minecraft.options.showSubtitles().get()) {
         soundManager.addListener(this);
         this.isListening = true;
      } else if (this.isListening && !this.minecraft.options.showSubtitles().get()) {
         soundManager.removeListener(this);
         this.isListening = false;
      }

      if (this.isListening) {
         ListenerTransform listener = soundManager.getListenerTransform();
         Vec3 position = listener.position();
         Vec3 forwards = listener.forward();
         Vec3 right = listener.right();
         double displayTimeMultiplier = this.minecraft.options.notificationDisplayTime().get();
         this.audibleSubtitles.clear();
         int width = 0;

         for (SubtitleOverlay.Subtitle subtitle : this.subtitles) {
            if (!subtitle.playedAt.isEmpty()) {
               subtitle.purgeOldInstances(3000.0 * displayTimeMultiplier);
            }

            if (subtitle.isAudibleFrom(position) && subtitle.isStillActive()) {
               this.audibleSubtitles.add(subtitle);
               width = Math.max(width, this.minecraft.font.width(subtitle.getText()));
            }
         }

         if (!this.audibleSubtitles.isEmpty()) {
            width += this.minecraft.font.width("<") + this.minecraft.font.width(" ") + this.minecraft.font.width(">") + this.minecraft.font.width(" ");
            if (!this.audibleSubtitles.isEmpty()) {
               graphics.nextStratum();
            }

            int row = 0;

            for (SubtitleOverlay.Subtitle subtitle : this.audibleSubtitles) {
               int alpha = 255;
               Component text = subtitle.getText();
               SubtitleOverlay.SoundPlayedAt closestRecentLocation = subtitle.getBestSubtitleCandidate(position);
               if (closestRecentLocation != null) {
                  Vec3 delta = closestRecentLocation.location.subtract(position).normalize();
                  double rightness = right.dot(delta);
                  double forwardness = forwards.dot(delta);
                  boolean inView = forwardness > 0.5;
                  int halfWidth = width / 2;
                  int height = 9;
                  int halfHeight = height / 2;
                  float scale = 1.0F;
                  int textWidth = this.minecraft.font.width(text);
                  int brightness = subtitle.getBrightness(closestRecentLocation, displayTimeMultiplier);
                  graphics.pose().pushMatrix();
                  graphics.pose().translate(graphics.guiWidth() - halfWidth * 1.0F - 2.0F, graphics.guiHeight() - 35 - row * (height + 1) * 1.0F);
                  graphics.pose().scale(1.0F, 1.0F);
                  graphics.fill(-halfWidth - 1, -halfHeight - 1, halfWidth + 1, halfHeight + 1, this.minecraft.options.getBackgroundColor(0.8F));
                  int textColor = ARGB.color(255, brightness, brightness, brightness);
                  if (!inView) {
                     if (rightness > 0.0) {
                        graphics.text(this.minecraft.font, ">", halfWidth - this.minecraft.font.width(">"), -halfHeight, textColor);
                     } else if (rightness < 0.0) {
                        graphics.text(this.minecraft.font, "<", -halfWidth, -halfHeight, textColor);
                     }
                  }

                  graphics.text(this.minecraft.font, text, -textWidth / 2, -halfHeight, textColor);
                  graphics.pose().popMatrix();
                  row++;
               }
            }
         }
      }
   }

   @Override
   public void onPlaySound(final SoundInstance sound, final WeighedSoundEvents soundEvent, final float range, final boolean soundEngineLoaded) {
      if (soundEvent.getSubtitle() != null) {
         Component text = soundEvent.getSubtitle();
         if (!this.subtitles.isEmpty()) {
            for (SubtitleOverlay.Subtitle subtitle : this.subtitles) {
               if (subtitle.getText().equals(text)) {
                  subtitle.refresh(new Vec3(sound.getX(), sound.getY(), sound.getZ()));
                  return;
               }
            }
         }

         this.subtitles.add(new SubtitleOverlay.Subtitle(text, range, new Vec3(sound.getX(), sound.getY(), sound.getZ()), sound.isLooping()));
      }
   }

   private record SoundPlayedAt(Vec3 location, long time) {
   }

   private static class Subtitle {
      private final Component text;
      private final float range;
      private final List<SubtitleOverlay.SoundPlayedAt> playedAt = new ArrayList<>();
      private final boolean looping;

      public Subtitle(final Component text, final float range, final Vec3 location, final boolean looping) {
         this.text = text;
         this.range = range;
         this.looping = looping;
         this.playedAt.add(new SubtitleOverlay.SoundPlayedAt(location, Util.getMillis()));
      }

      private int getBrightness(final SubtitleOverlay.SoundPlayedAt closestRecentLocation, final double displayTimeMultiplier) {
         int displayFullBrightnessTime = this.looping ? 500 : 0;
         return Mth.floor(
            Mth.clampedLerp(
               (float)Math.max(0L, Util.getMillis() - closestRecentLocation.time - displayFullBrightnessTime)
                  / (float)((3000L - displayFullBrightnessTime) * displayTimeMultiplier),
               255.0F,
               75.0F
            )
         );
      }

      public Component getText() {
         return this.text;
      }

      public SubtitleOverlay.@Nullable SoundPlayedAt getBestSubtitleCandidate(final Vec3 position) {
         if (this.playedAt.isEmpty()) {
            return null;
         } else {
            return this.playedAt.size() == 1
               ? (SubtitleOverlay.SoundPlayedAt)this.playedAt.getFirst()
               : this.playedAt
                  .stream()
                  .filter(soundPlayedAt -> soundPlayedAt.location.closerThan(position, this.range))
                  .max(Comparator.comparingLong(SubtitleOverlay.SoundPlayedAt::time).thenComparingDouble(sound -> sound.location.distanceTo(position)))
                  .orElse(null);
         }
      }

      public void refresh(final Vec3 location) {
         this.playedAt.removeIf(soundPlayedAt -> location.equals(soundPlayedAt.location()));
         this.playedAt.add(new SubtitleOverlay.SoundPlayedAt(location, Util.getMillis()));
      }

      public boolean isAudibleFrom(final Vec3 camera) {
         if (Float.isInfinite(this.range)) {
            return true;
         }

         if (this.playedAt.isEmpty()) {
            return false;
         }

         SubtitleOverlay.SoundPlayedAt closest = this.getBestSubtitleCandidate(camera);
         return closest == null ? false : camera.closerThan(closest.location, this.range);
      }

      public void purgeOldInstances(final double maxAge) {
         long currentTime = Util.getMillis();
         this.playedAt.removeIf(soundPlayedAt -> currentTime - soundPlayedAt.time() > maxAge);
      }

      public boolean isStillActive() {
         return !this.playedAt.isEmpty();
      }
   }
}

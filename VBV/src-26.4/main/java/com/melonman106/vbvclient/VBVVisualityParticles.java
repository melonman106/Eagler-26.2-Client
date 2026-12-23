package com.melonman106.vbvclient;

import com.mojang.math.Axis;
import java.util.HashMap;
import java.util.Map;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.BiomeColors;
import net.minecraft.client.renderer.state.level.QuadParticleRenderState;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import org.joml.Quaternionf;

/**
 * The particles Visuality adds. Each one is a small {@link SingleQuadParticle} that uses the pack's own sprites from the
 * particle atlas ({@code visuality:sparkle_0}, {@code visuality:water_circle_0}, ...), copied from the Visuality mod.
 * The sprites are looked up once per reload and cached, because a spawn can happen many times a tick.
 */
final class VBVVisualityParticles {
    private static final Quaternionf FLAT = Axis.XP.rotationDegrees(-90.0F);
    private static final Map<String, TextureAtlasSprite> SPRITES = new HashMap<>();

    private VBVVisualityParticles() {}

    /** Forgets the sprites of the last resource reload (the particle atlas makes new sprite objects). */
    static void clearSprites() {
        SPRITES.clear();
    }

    private static TextureAtlasSprite sprite(String name) {
        if (SPRITES.containsKey(name)) return SPRITES.get(name);
        TextureAtlasSprite found = null;
        try {
            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft != null && minecraft.getAtlasManager() != null) {
                TextureAtlasSprite candidate = minecraft.getAtlasManager().get(
                    new net.minecraft.client.resources.model.sprite.SpriteId(TextureAtlas.LOCATION_PARTICLES,
                        Identifier.fromNamespaceAndPath("visuality", name)));
                if (candidate != null && candidate.contents() != null
                    && !"missingno".equals(candidate.contents().name().getPath())) {
                    found = candidate;
                }
            }
        } catch (Throwable ignored) {
            // a sprite that is not stitched yet stays missing until the next spawn
        }
        SPRITES.put(name, found);
        return found;
    }

    private static TextureAtlasSprite[] frames(String prefix, int count) {
        TextureAtlasSprite[] out = new TextureAtlasSprite[count];
        int n = 0;
        for (int i = 0; i < count; i++) {
            TextureAtlasSprite s = sprite(prefix + i);
            if (s != null) out[n++] = s;
        }
        if (n == 0) return null;
        if (n == count) return out;
        TextureAtlasSprite[] trimmed = new TextureAtlasSprite[n];
        System.arraycopy(out, 0, trimmed, 0, n);
        return trimmed;
    }

    private static TextureAtlasSprite[] single(String name) {
        TextureAtlasSprite s = sprite(name);
        return s == null ? null : new TextureAtlasSprite[] {s};
    }

    private static void add(Particle particle) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft != null && minecraft.particleEngine != null) minecraft.particleEngine.add(particle);
    }

    static void sparkle(ClientLevel level, double x, double y, double z) {
        TextureAtlasSprite[] sprites = frames("sparkle_", 6);
        if (sprites != null) add(new VBVVisualityParticle(level, x, y, z, 0, 0, 0, sprites, Kind.SPARKLE, 0, 0));
    }

    static void waterCircle(ClientLevel level, double x, double y, double z, boolean colored) {
        TextureAtlasSprite[] sprites = frames("water_circle_", 5);
        if (sprites == null) return;
        int color = 0;
        if (colored) {
            try {
                color = BiomeColors.getAverageWaterColor(level, BlockPos.containing(x, y, z));
            } catch (Throwable ignored) {
                color = 0;
            }
        }
        add(new VBVVisualityParticle(level, x, y, z, 0, 0, 0, sprites, Kind.WATER_CIRCLE, colored ? color : -1, 0));
    }

    static void soul(ClientLevel level, double x, double y, double z) {
        TextureAtlasSprite[] sprites = frames("soul_", 11);
        if (sprites != null) add(new VBVVisualityParticle(level, x, y, z, 0, 0, 0, sprites, Kind.SOUL, 0, 0));
    }

    static void charge(ClientLevel level, double x, double y, double z) {
        TextureAtlasSprite[] sprites = {
            sprite("charge_0"), sprite("empty"), sprite("charge_1"), sprite("empty"),
            sprite("charge_2"), sprite("empty"), sprite("charge_3")
        };
        int n = 0;
        for (TextureAtlasSprite s : sprites) if (s != null) n++;
        if (n == 0) return;
        TextureAtlasSprite[] compact = new TextureAtlasSprite[n];
        int at = 0;
        for (TextureAtlasSprite s : sprites) if (s != null) compact[at++] = s;
        add(new VBVVisualityParticle(level, x, y, z, 0, 0, 0, compact, Kind.CHARGE, 0, 0));
    }

    static void slime(ClientLevel level, double x, double y, double z, int color, float size, String sizeName) {
        TextureAtlasSprite[] sprites = frames(sizeName + "_slime_blob_", 4);
        if (sprites != null) add(new VBVVisualityParticle(level, x, y, z, 0, 0, 0, sprites, Kind.SLIME, color, size));
    }

    static void falling(ClientLevel level, double x, double y, double z, String sprite) {
        TextureAtlasSprite[] sprites = single(sprite);
        if (sprites != null) add(new VBVVisualityParticle(level, x, y, z, 0, 0, 0, sprites, Kind.FALLING, 0, 0));
    }

    static void feather(ClientLevel level, double x, double y, double z, String sprite) {
        TextureAtlasSprite[] sprites = single(sprite);
        if (sprites != null) add(new VBVVisualityParticle(level, x, y, z, 0, 0, 0, sprites, Kind.FEATHER, 0, 0));
    }

    private enum Kind { SPARKLE, CHARGE, SOUL, WATER_CIRCLE, SLIME, FALLING, FEATHER }

    private static final class VBVVisualityParticle extends SingleQuadParticle {
        private final Kind kind;
        private final TextureAtlasSprite[] frames;
        private float rotationSpeed;
        private float landedRoll;
        private boolean landed;

        private VBVVisualityParticle(ClientLevel level, double x, double y, double z, double xd, double yd, double zd,
                                     TextureAtlasSprite[] frames, Kind kind, int color, float size) {
            super(level, x, y, z, xd, yd, zd, frames[0]);
            this.frames = frames;
            this.kind = kind;
            switch (kind) {
                case SPARKLE -> {
                    this.lifetime = 5 + this.random.nextInt(4);
                    this.setParticleSpeed(0, 0, 0);
                    this.scale(1.1F);
                    this.setFrame();
                }
                case CHARGE -> {
                    this.lifetime = 8 + this.random.nextInt(4);
                    this.setParticleSpeed(0, 0, 0);
                    this.scale(1.25F);
                    this.setFrame();
                }
                case SOUL -> {
                    this.xd = (this.random.nextDouble() * 2.0 - 1.0) / 10.0;
                    this.yd = 0.1 + this.random.nextDouble() / 10.0;
                    this.zd = (this.random.nextDouble() * 2.0 - 1.0) / 10.0;
                    this.lifetime = 16 + this.random.nextInt(5);
                    this.scale(3.0F + this.random.nextFloat());
                    this.setFrame();
                }
                case WATER_CIRCLE -> {
                    this.lifetime = 5 + this.random.nextInt(3);
                    this.setParticleSpeed(0, 0, 0);
                    if (color >= 0) {
                        this.setColor(ARGB.red(color) / 255.0F, ARGB.green(color) / 255.0F, ARGB.blue(color) / 255.0F);
                    }
                    this.scale(2.0F + this.random.nextInt(11) / 10.0F);
                    this.setFrame();
                }
                case SLIME -> {
                    if (color >= 0) {
                        this.setColor(ARGB.red(color) / 255.0F, ARGB.green(color) / 255.0F, ARGB.blue(color) / 255.0F);
                    }
                    this.setAlpha(0.8F);
                    this.xd *= 0.1;
                    this.yd *= 0.1;
                    this.zd *= 0.1;
                    this.gravity = 1.0F;
                    this.scale(size + this.random.nextInt(6) / 10.0F);
                    this.lifetime = 10 + this.random.nextInt(7);
                    this.setSprite(frames[this.random.nextInt(frames.length)]);
                }
                case FALLING -> {
                    this.friction = 0.96F;
                    this.x += (this.random.nextFloat() - this.random.nextFloat()) * 0.05F;
                    this.y += (this.random.nextFloat() - this.random.nextFloat()) * 0.05F;
                    this.z += (this.random.nextFloat() - this.random.nextFloat()) * 0.05F;
                    this.scale(1.1F + this.random.nextInt(6) / 10.0F);
                    this.roll = this.oRoll = this.random.nextFloat() * (float) (Math.PI * 2.0);
                    this.yd = -0.25;
                    this.lifetime = (int) (8.0 / (this.random.nextFloat() * 0.8 + 0.2)) + 12;
                }
                case FEATHER -> {
                    this.friction = 0.96F;
                    this.x += (this.random.nextFloat() - this.random.nextFloat()) * 0.05F;
                    this.y += (this.random.nextFloat() - this.random.nextFloat()) * 0.05F;
                    this.z += (this.random.nextFloat() - this.random.nextFloat()) * 0.05F;
                    this.scale(0.85F + this.random.nextInt(6) / 10.0F);
                    this.roll = this.oRoll = this.random.nextFloat() * (float) (Math.PI * 2.0);
                    this.yd = -0.25;
                    this.lifetime = (int) (8.0 / (this.random.nextFloat() * 0.8 + 0.2)) + 12;
                    this.rotationSpeed = (this.random.nextBoolean() ? 1.0F : -1.0F) * 0.03F;
                }
            }
        }

        private void setFrame() {
            if (this.removed || this.frames.length == 0) return;
            if (this.frames.length == 1) {
                this.setSprite(this.frames[0]);
                return;
            }
            int index = (int) ((float) this.age * this.frames.length / Math.max(1, this.lifetime));
            this.setSprite(this.frames[Math.max(0, Math.min(this.frames.length - 1, index))]);
        }

        @Override
        public void tick() {
            switch (this.kind) {
                case SPARKLE, CHARGE -> {
                    if (this.age++ >= this.lifetime) this.remove();
                    else this.setFrame();
                }
                case WATER_CIRCLE -> {
                    if (this.age > this.lifetime / 2) {
                        this.setAlpha(1.0F - ((float) this.age - (float) (this.lifetime / 2)) / (float) this.lifetime);
                    }
                    if (this.age++ >= this.lifetime) this.remove();
                    else this.setFrame();
                }
                case SLIME -> {
                    if (this.age > this.lifetime / 2) {
                        this.setAlpha(1.0F - ((float) this.age - (float) (this.lifetime / 2)) / (float) this.lifetime);
                    }
                    super.tick();
                    if (this.onGround) {
                        this.gravity = 0.0F;
                        this.setParticleSpeed(0, 0, 0);
                        this.setPos(this.xo, this.yo + 0.1, this.zo);
                    }
                }
                case SOUL -> {
                    super.tick();
                    this.setFrame();
                }
                case FALLING -> {
                    if (this.age > this.lifetime / 2) {
                        this.setAlpha(1.0F - ((float) this.age - (float) (this.lifetime / 2)) / (float) this.lifetime);
                    }
                    super.tick();
                    if (this.age == 1) {
                        this.xd += (this.random.nextDouble() * 2.0 - 1.0) * 0.2;
                        this.yd = 0.3 + this.random.nextInt(11) / 100.0;
                        this.zd += (this.random.nextDouble() * 2.0 - 1.0) * 0.2;
                    } else if (this.age <= 10) {
                        this.yd -= 0.05 + this.age / 200.0;
                    }
                    if (this.onGround) {
                        this.setParticleSpeed(0, 0, 0);
                        this.setPos(this.xo, this.yo + 0.1, this.zo);
                    }
                }
                case FEATHER -> {
                    this.oRoll = this.roll;
                    if (!this.onGround) {
                        this.roll += this.rotationSpeed;
                        if (this.roll > (float) (Math.PI * 2.0)) {
                            this.roll -= (float) (Math.PI * 2.0);
                            this.oRoll -= (float) (Math.PI * 2.0);
                        } else if (this.roll < 0.0F) {
                            this.roll += (float) (Math.PI * 2.0);
                            this.oRoll += (float) (Math.PI * 2.0);
                        }
                    } else if (!this.landed) {
                        this.landed = true;
                        this.landedRoll = this.roll;
                    }
                    if (this.age > this.lifetime / 2) {
                        this.setAlpha(1.0F - ((float) this.age - (float) (this.lifetime / 2)) / (float) this.lifetime);
                    }
                    super.tick();
                    if (this.landed) {
                        this.roll = this.landedRoll;
                        this.oRoll = this.landedRoll;
                    }
                    if (this.age == 1) {
                        this.xd += (this.random.nextDouble() * 2.0 - 1.0) * 0.2;
                        this.yd = 0.3 + this.random.nextInt(11) / 100.0;
                        this.zd += (this.random.nextDouble() * 2.0 - 1.0) * 0.2;
                    } else if (this.age <= 10) {
                        this.yd -= 0.05;
                    }
                    if (this.onGround) {
                        this.setParticleSpeed(0, 0, 0);
                        this.setPos(this.xo, this.yo + 0.1, this.zo);
                    }
                }
            }
        }

        @Override
        protected int getLightCoords(float partialTick) {
            return this.kind == Kind.SPARKLE ? 15728880 : super.getLightCoords(partialTick);
        }

        @Override
        protected Layer getLayer() {
            return Layer.TRANSLUCENT;
        }

        @Override
        protected void extractRotatedQuad(QuadParticleRenderState state, Camera camera, Quaternionf rotation, float ticks) {
            super.extractRotatedQuad(state, camera, this.kind == Kind.WATER_CIRCLE ? FLAT : rotation, ticks);
        }
    }
}

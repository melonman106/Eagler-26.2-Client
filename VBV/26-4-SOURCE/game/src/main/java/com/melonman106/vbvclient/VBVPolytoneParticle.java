package com.melonman106.vbvclient;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.SingleQuadParticle;
import net.minecraft.client.renderer.pipeline.RenderPipelines;
import net.minecraft.client.renderer.pipeline.variant.ParticleRenderPipelineVariant;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.util.LightCoordsUtil;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * One running instance of a Polytone custom particle.
 *
 * <p>The definition supplies values at spawn ({@code initializer}) and per tick ({@code ticker}).
 * Those values are expressions over the particle ({@code o}), the player ({@code p}), the world
 * ({@code g}) and a random source ({@code r}); they are evaluated by the interpreter in
 * {@link VBVPolytoneExpr}. Movement is the vanilla particle movement, then the pack's ticker, in
 * the same order as Polytone's own instance so gravity, collision and expression physics agree.</p>
 */
final class VBVPolytoneParticle extends SingleQuadParticle {
    private final VBVPolytoneParticles.Definition definition;
    private final Ctx context;
    private final int chosenSprite;
    /** Alpha before the GPU-style fade ramp is applied. */
    private float fadeBaseAlpha = 1.0F;

    VBVPolytoneParticle(ClientLevel level, double x, double y, double z,
                        double xd, double yd, double zd, double initialRoll,
                        VBVPolytoneParticles.Definition definition, RandomSource random,
                        Particle template) {
        super(level, x, y, z, initialSprite(definition, template));
        this.definition = definition;
        this.xd = xd;
        this.yd = yd;
        this.zd = zd;
        this.chosenSprite = random.nextInt(1 << 20);
        this.context = new Ctx(level, definition, random);
        this.context.x = x;
        this.context.y = y;
        this.context.z = z;
        this.context.xd = xd;
        this.context.yd = yd;
        this.context.zd = zd;
        this.context.age = 0;
        this.context.lifetime = 20;
        this.context.size = 0.1D;
        this.context.alpha = 1.0D;
        this.context.red = 1.0D;
        this.context.green = 1.0D;
        this.context.blue = 1.0D;
        this.context.roll = 0.0D;
        this.context.custom = 0.0D;

        this.setSize(0.1F, 0.1F);
        this.hasPhysics = definition.hasPhysics;
        this.gravity = (float) definition.gravity;
        this.friction = 0.98F;

        applyInitializer();
        if (Double.isFinite(initialRoll)) {
            this.roll = (float) initialRoll;
            this.context.roll = this.roll;
        }
        if (definition.randomSprite && definition.textures != null && !definition.textures.isEmpty()) {
            int frames = Math.max(1, frameCount());
            int frame = VBVPolytoneAtlas.frame(true, random, chosenSprite, 0, this.lifetime, frames);
            this.setSprite(VBVPolytoneAtlas.sprite(definition, frame));
        }

        this.oRoll = this.roll;
        this.context.lifetime = this.lifetime;
        this.context.age = 0;
        this.context.size = this.quadSize;
        this.context.alpha = this.alpha;
        this.context.red = this.rCol;
        this.context.green = this.gCol;
        this.context.blue = this.bCol;
        this.context.roll = this.roll;

        // Polytone runs the ticker once at age 0 before the first render, then resets the age.
        runTicker();
        this.age = 0;
        this.fadeBaseAlpha = this.alpha;
        applyFade();
        if ("invisible".equals(definition.renderType)) this.alpha = 0.0F;
    }

    /** A custom texture when the definition has one, otherwise the replaced vanilla sprite. */
    private static TextureAtlasSprite initialSprite(VBVPolytoneParticles.Definition definition, Particle template) {
        if (definition.textures != null && !definition.textures.isEmpty()) {
            return VBVPolytoneAtlas.sprite(definition, 0);
        }
        if (template instanceof SingleQuadParticle quad && quad.vbvSprite() != null) {
            return quad.vbvSprite();
        }
        return VBVPolytoneAtlas.sprite(definition, 0);
    }

    private void applyInitializer() {
        Map<String, VBVPolytoneExpr.Program> initializer = definition.initializer;
        double lifetime = value(initializer.get("lifetime"), 20.0D);
        this.lifetime = Math.max(1, (int) Math.min(100000.0D, lifetime));
        context.lifetime = this.lifetime;
        double size = value(initializer.get("size"), 0.1D);
        this.quadSize = (float) Math.max(0.0D, Math.min(64.0D, size));
        context.size = this.quadSize;
        this.alpha = (float) clamp(value(initializer.get("alpha"), 1.0D), 0.0D, 1.0D);
        this.rCol = (float) clamp(value(initializer.get("red"), 1.0D), 0.0D, 1.0D);
        this.gCol = (float) clamp(value(initializer.get("green"), 1.0D), 0.0D, 1.0D);
        this.bCol = (float) clamp(value(initializer.get("blue"), 1.0D), 0.0D, 1.0D);
        this.roll = (float) value(initializer.get("roll"), 0.0D);
        context.roll = this.roll;
        context.custom = value(initializer.get("custom"), 0.0D);
        this.xd = value(initializer.get("dx"), this.xd);
        this.yd = value(initializer.get("dy"), this.yd);
        this.zd = value(initializer.get("dz"), this.zd);
        context.xd = this.xd;
        context.yd = this.yd;
        context.zd = this.zd;
        double friction = value(initializer.get("friction"), 0.98D);
        this.friction = (float) clamp(friction, 0.0D, 1.0D);
        if (initializer.containsKey("has_physics")) {
            this.hasPhysics = value(initializer.get("has_physics"), this.hasPhysics ? 1.0D : 0.0D) != 0.0D;
        }
        double hitboxSize = value(initializer.get("hitbox_size"), definition.hitboxSize);
        if (hitboxSize > 0.0D) {
            float hitbox = (float) Math.max(0.01D, Math.min(1.0D, hitboxSize));
            this.setSize(hitbox, hitbox);
        }
        if (definition.offset != null) {
            this.setPos(this.x + definition.offset[0], this.y + definition.offset[1], this.z + definition.offset[2]);
            this.xo = this.x;
            this.yo = this.y;
            this.zo = this.z;
            context.x = this.x;
            context.y = this.y;
            context.z = this.z;
        }

        // A particle_modifier may add a colormap or tweak the initial values. The pack uses this
        // for its leaf types and vanilla flame/smoke/splash particles.
        VBVPolytoneParticles.ParticleModifier modifier = VBVPolytone.particleModifier(definition.id);
        String colormap = definition.colormap;
        if (modifier != null) {
            applyModifier(modifier);
            if (colormap == null) colormap = modifier.colormap;
        }
        if (colormap != null) applyColormap(colormap);
        this.fadeBaseAlpha = this.alpha;
        this.context.size = this.quadSize;
        this.context.alpha = this.alpha;
        this.context.red = this.rCol;
        this.context.green = this.gCol;
        this.context.blue = this.bCol;
    }

    private void applyModifier(VBVPolytoneParticles.ParticleModifier modifier) {
        if (modifier.size != null) {
            double value = modifier.size.eval(context).number();
            if (Double.isFinite(value)) {
                this.quadSize = (float) Math.max(0.0D, Math.min(64.0D, value));
                context.size = this.quadSize;
            }
        }
        if (modifier.red != null) this.rCol = (float) clamp(modifier.red.eval(context).number(), 0.0D, 1.0D);
        if (modifier.green != null) this.gCol = (float) clamp(modifier.green.eval(context).number(), 0.0D, 1.0D);
        if (modifier.blue != null) this.bCol = (float) clamp(modifier.blue.eval(context).number(), 0.0D, 1.0D);
        if (modifier.alpha != null) this.alpha = (float) clamp(modifier.alpha.eval(context).number(), 0.0D, 1.0D);
        context.red = this.rCol;
        context.green = this.gCol;
        context.blue = this.bCol;
        context.alpha = this.alpha;
    }

    private void applyColormap(String colormap) {
        int color = VBVPolytone.colormapColor(colormap, level, BlockPos.containing(x, y, z), 0xFFFFFFFF);
        if (color == 0xFFFFFFFF) return;
        this.rCol = ((color >>> 16) & 0xFF) / 255.0F;
        this.gCol = ((color >>> 8) & 0xFF) / 255.0F;
        this.bCol = (color & 0xFF) / 255.0F;
    }

    private void runTicker() {
        Map<String, VBVPolytoneExpr.Program> ticker = definition.ticker;
        if (ticker.isEmpty()) return;
        context.age = this.age;
        context.lifetime = this.lifetime;
        context.size = this.quadSize;
        context.alpha = this.alpha;
        context.red = this.rCol;
        context.green = this.gCol;
        context.blue = this.bCol;
        context.roll = this.roll;
        context.x = this.x;
        context.y = this.y;
        context.z = this.z;
        context.xd = this.xd;
        context.yd = this.yd;
        context.zd = this.zd;
        for (Map.Entry<String, VBVPolytoneExpr.Program> entry : ticker.entrySet()) {
            VBVPolytoneExpr.Val value = entry.getValue().eval(context);
            applyTicker(entry.getKey(), value);
        }
        this.xd = context.xd;
        this.yd = context.yd;
        this.zd = context.zd;
        this.context.size = this.quadSize;
        this.context.alpha = this.alpha;
        this.context.red = this.rCol;
        this.context.green = this.gCol;
        this.context.blue = this.bCol;
        this.context.roll = this.roll;
    }

    private void applyTicker(String key, VBVPolytoneExpr.Val value) {
        double number = value.number();
        if (!Double.isFinite(number)) return;
        switch (key.toLowerCase(Locale.ROOT)) {
            case "dx" -> this.xd = number;
            case "dy" -> this.yd = number;
            case "dz" -> this.zd = number;
                            case "alpha" -> {
                    this.alpha = (float) clamp(number, 0.0D, 1.0D);
                    this.fadeBaseAlpha = this.alpha;
                }
            case "size" -> this.quadSize = (float) Math.max(0.0D, Math.min(64.0D, number));
            case "red" -> this.rCol = (float) clamp(number, 0.0D, 1.0D);
            case "green" -> this.gCol = (float) clamp(number, 0.0D, 1.0D);
            case "blue" -> this.bCol = (float) clamp(number, 0.0D, 1.0D);
            case "roll" -> this.roll = (float) number;
            case "custom" -> context.custom = number;
            case "remove_condition" -> {
                if (value.truthy()) this.remove();
            }
            default -> {
                // rotation fields are used by the model/rotation modes this port does not draw.
            }
        }
    }

    @Override
    public void tick() {
        if (this.removed) return;
        if (this.age >= this.lifetime) {
            this.remove();
            return;
        }
        if (definition.killWhenNotInView) {
            // A cheap stand-in for Polytone's frustum notification: keep only nearby particles.
            double dx = this.x - VBVPolytone.playerX();
            double dy = this.y - VBVPolytone.playerY();
            double dz = this.z - VBVPolytone.playerZ();
            if (dx * dx + dy * dy + dz * dz > 128.0D * 128.0D) {
                this.remove();
                return;
            }
        }
        // The sprite animates before movement, as SpriteSet.get(age, lifetime) does.
        if (!definition.randomSprite) setAnimatedSprite();
        super.tick();
        if (this.removed) return;
        if (this.age % Math.max(1, definition.tickRate) == 0) {
            runTicker();
            applyFade();
            if ("invisible".equals(definition.renderType)) this.alpha = 0.0F;
            VBVPolytone.spawnNested(this.level, definition, this.x, this.y, this.z, context.custom, this.age, this.random);
        } else {
            applyFade();
        }
        if (this.age > 1 && definition.killWhenStill
            && this.x == this.xo && this.y == this.yo && this.z == this.zo) {
            this.remove();
            return;
        }
        if (definition.killBelowHeightmap) {
            BlockPos pos = BlockPos.containing(this.x, this.y, this.z);
            if (this.level.hasChunkAt(pos)) {
                int height = this.level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ());
                if (this.y < height - 0.5D) {
                    this.remove();
                    return;
                }
            }
        }
        if (!"any".equals(definition.liquidAffinity)) {
            BlockPos pos = BlockPos.containing(this.x, this.y, this.z);
            if (this.level.hasChunkAt(pos)) {
                BlockState state = this.level.getBlockState(pos);
                boolean liquid = !state.getFluidState().isEmpty();
                boolean wantsLiquid = "liquid".equals(definition.liquidAffinity)
                    || "liquids".equals(definition.liquidAffinity);
                boolean wantsDry = "non_liquid".equals(definition.liquidAffinity)
                    || "non_liquids".equals(definition.liquidAffinity)
                    || "non-liquids".equals(definition.liquidAffinity);
                if ((wantsLiquid && !liquid) || (wantsDry && liquid)) {
                    this.remove();
                }
            }
        }
    }

    /** GPU particles express fade as [in, out] fractions of the lifetime. */
    private void applyFade() {
        if (definition.fadeIn <= 0.0D && definition.fadeOut <= 0.0D) return;
        float factor = 1.0F;
        float progress = lifetime <= 0 ? 1.0F : Math.min(1.0F, (float) age / lifetime);
        if (definition.fadeIn > 0.0D && progress < definition.fadeIn) {
            factor *= (float) Math.max(0.0D, progress / definition.fadeIn);
        }
        if (definition.fadeOut > 0.0D && progress > 1.0D - definition.fadeOut) {
            factor *= (float) Math.max(0.0D, (1.0D - progress) / definition.fadeOut);
        }
        this.alpha = (float) clamp(fadeBaseAlpha * factor, 0.0D, 1.0D);
    }

    private void setAnimatedSprite() {
        if (definition.textures == null || definition.textures.isEmpty()) return;
        int frames = frameCount();
        if (frames <= 1) return;
        int frame = VBVPolytoneAtlas.frame(false, this.random, this.chosenSprite,
            this.age, this.lifetime, frames);
        this.setSprite(VBVPolytoneAtlas.sprite(definition, frame));
    }

    private int frameCount() {
        VBVPolytoneAtlas.SpriteSet set = VBVPolytoneAtlas.set(definition);
        return set == null ? 1 : set.frames.size();
    }

    @Override
    public void move(double xa, double ya, double za) {
        super.move(xa, ya, za);
        if (definition.killOnContact && this.age > 1) {
            double dx = this.x - (this.xo + xa);
            double dy = this.y - (this.yo + ya);
            double dz = this.z - (this.zo + za);
            if (dx * dx + dy * dy + dz * dz > 1.0E-6D) {
                this.remove();
                this.xd = 0.0D;
                this.yd = 0.0D;
                this.zd = 0.0D;
            }
        }
    }

    @Override
    public SingleQuadParticle.FacingCameraMode getFacingCameraMode() {
        String mode = definition.rotationMode == null ? "" : definition.rotationMode;
        if ("look_at_y".equals(mode)) return SingleQuadParticle.FacingCameraMode.LOOKAT_Y;
        if ("look_up".equals(mode)) {
            return (target, camera, partialTick) -> target.rotationX((float) (Math.PI / 2.0D));
        }
        if ("movement_aligned".equals(mode)) {
            return (target, camera, partialTick) -> {
                float vx = (float) this.xd;
                float vy = (float) this.yd;
                float vz = (float) this.zd;
                float length = (float) Math.sqrt(vx * vx + vy * vy + vz * vz);
                if (length < 1.0E-4F) {
                    target.set(camera.rotation());
                    return;
                }
                target.rotationTo(new Vector3f(0.0F, 1.0F, 0.0F),
                    new Vector3f(vx / length, vy / length, vz / length));
            };
        }
        return SingleQuadParticle.FacingCameraMode.LOOKAT_XYZ;
    }

    @Override
    protected int getLightCoords(float partialTick) {
        if (definition.lightLevel >= 0) {
            BlockPos pos = BlockPos.containing(this.x, this.y, this.z);
            int sky = this.level.hasChunkAt(pos) ? this.level.getBrightness(LightLayer.SKY, pos) : 15;
            int block = this.definition.lit ? Math.max(definition.lightLevel,
                this.level.hasChunkAt(pos) ? this.level.getBrightness(LightLayer.BLOCK, pos) : 0) : definition.lightLevel;
            return LightCoordsUtil.pack(block, sky);
        }
        return super.getLightCoords(partialTick);
    }

    @Override
    protected SingleQuadParticle.Layer getLayer() {
        Identifier atlas = this.sprite == null ? null : this.sprite.atlasLocation();
        boolean opaque = "opaque".equals(definition.renderType) || "cutout".equals(definition.renderType);
        if (atlas == null || atlas.getNamespace().equals("minecraft")) {
            return opaque ? SingleQuadParticle.Layer.OPAQUE : SingleQuadParticle.Layer.TRANSLUCENT;
        }
        return new SingleQuadParticle.Layer(!opaque, atlas, stage -> opaque
            ? (stage == null ? RenderPipelines.particle(new RenderPipelines.ParticleParameters(ParticleRenderPipelineVariant.OPAQUE, stage)) : null)
            : RenderPipelines.particle(new RenderPipelines.ParticleParameters(ParticleRenderPipelineVariant.TRANSLUCENT, stage)));
    }

    @Override
    public void remove() {
        if (!this.removed) VBVPolytone.releaseParticle(definition);
        super.remove();
    }

    @Override
    public float getQuadSize(float partialTick) {
        return this.quadSize;
    }

    private double value(VBVPolytoneExpr.Program program, double fallback) {
        if (program == null) return fallback;
        double value = program.eval(context).number();
        return Double.isFinite(value) ? value : fallback;
    }

    private static double clamp(double value, double min, double max) {
        return value < min ? min : Math.min(value, max);
    }

    /** The expression context for one particle: {@code o}, {@code p}, {@code g} and {@code r}. */
    private static final class Ctx extends VBVPolytoneExpr.BaseContext {
        private final ClientLevel level;
        private final VBVPolytoneParticles.Definition definition;
        private final RandomSource random;
        double x;
        double y;
        double z;
        double xd;
        double yd;
        double zd;
        int age;
        int lifetime;
        double size;
        double alpha;
        double red;
        double green;
        double blue;
        double roll;
        double custom;

        Ctx(ClientLevel level, VBVPolytoneParticles.Definition definition, RandomSource random) {
            this.level = level;
            this.definition = definition;
            this.random = random;
        }

        @Override
        protected double rand() {
            return random.nextDouble();
        }

        @Override
        public VBVPolytoneExpr.Val variable(String name) {
            String key = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            return switch (key) {
                case "o", "object" -> VBVPolytoneExpr.Val.object("o");
                case "p", "player" -> VBVPolytoneExpr.Val.object("p");
                case "g", "global" -> VBVPolytoneExpr.Val.object("g");
                case "r", "random" -> VBVPolytoneExpr.Val.object("r");
                case "v" -> VBVPolytoneExpr.Val.object("v");
                case "age" -> VBVPolytoneExpr.Val.number(age);
                case "lifetime", "life" -> VBVPolytoneExpr.Val.number(lifetime);
                case "size" -> VBVPolytoneExpr.Val.number(size);
                case "alpha" -> VBVPolytoneExpr.Val.number(alpha);
                case "red" -> VBVPolytoneExpr.Val.number(red);
                case "green" -> VBVPolytoneExpr.Val.number(green);
                case "blue" -> VBVPolytoneExpr.Val.number(blue);
                case "roll" -> VBVPolytoneExpr.Val.number(roll);
                case "custom" -> VBVPolytoneExpr.Val.number(custom);
                case "dx" -> VBVPolytoneExpr.Val.number(xd);
                case "dy" -> VBVPolytoneExpr.Val.number(yd);
                case "dz" -> VBVPolytoneExpr.Val.number(zd);
                case "x" -> VBVPolytoneExpr.Val.number(x);
                case "y" -> VBVPolytoneExpr.Val.number(y);
                case "z" -> VBVPolytoneExpr.Val.number(z);
                case "distance_squared" -> VBVPolytoneExpr.Val.number(distanceSquared());
                case "player_x" -> VBVPolytoneExpr.Val.number(playerX());
                case "player_y" -> VBVPolytoneExpr.Val.number(playerY());
                case "player_z" -> VBVPolytoneExpr.Val.number(playerZ());
                case "player_speed_squared" -> VBVPolytoneExpr.Val.number(playerSpeedSquared());
                case "day_time" -> VBVPolytoneExpr.Val.number(level.getOverworldClockTime());
                case "time" -> VBVPolytoneExpr.Val.number(level.getGameTime());
                case "rain" -> VBVPolytoneExpr.Val.number(level.getRainLevel(1.0F));
                case "sky_light" -> VBVPolytoneExpr.Val.number(skyLight());
                case "render_distance" -> VBVPolytoneExpr.Val.number(renderDistance());
                case "pos_x" -> VBVPolytoneExpr.Val.number(Math.floor(x));
                case "pos_y" -> VBVPolytoneExpr.Val.number(Math.floor(y));
                case "pos_z" -> VBVPolytoneExpr.Val.number(Math.floor(z));
                default -> super.variable(name);
            };
        }

        @Override
        public VBVPolytoneExpr.Val function(String name, List<VBVPolytoneExpr.Val> args) {
            String key = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            if (key.equals("config")) {
                if (args == null || args.isEmpty()) return VBVPolytoneExpr.Val.string("");
                String id = VBVPolytoneCore.id(args.get(0).string());
                return id == null ? VBVPolytoneExpr.Val.string("") : VBVPolytoneMeta.valueAsVal(id);
            }
            if (key.equals("colormap")) {
                if (args == null || args.isEmpty()) return VBVPolytoneExpr.Val.number(0xFFFFFFFF);
                String id = VBVPolytoneCore.id(args.get(0).string());
                if (id == null) return VBVPolytoneExpr.Val.number(0xFFFFFFFF);
                double cx = args.size() > 1 ? args.get(1).number() : x;
                double cy = args.size() > 2 ? args.get(2).number() : y;
                double cz = args.size() > 3 ? args.get(3).number() : z;
                return VBVPolytoneExpr.Val.number(VBVPolytone.colormapColor(id, level,
                    BlockPos.containing(cx, cy, cz), 0xFFFFFFFF));
            }
            if (key.equals("sound")) return VBVPolytoneExpr.Val.zero();
            return super.function(name, args);
        }

        @Override
        public VBVPolytoneExpr.Val member(VBVPolytoneExpr.Val target, String name, List<VBVPolytoneExpr.Val> args) {
            String token = target == null ? null : target.objectToken();
            String key = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            if ("o".equals(token) && args != null && !args.isEmpty()) {
                // Polytone's object contexts use setter calls such as o.custom(value).
                setMember(target, name, args, args.get(0));
                return args.get(0);
            }
            if ("o".equals(token)) {
                return switch (key) {
                    case "age" -> VBVPolytoneExpr.Val.number(age);
                    case "life", "lifetime" -> VBVPolytoneExpr.Val.number(lifetime);
                    case "x" -> VBVPolytoneExpr.Val.number(x);
                    case "y" -> VBVPolytoneExpr.Val.number(y);
                    case "z" -> VBVPolytoneExpr.Val.number(z);
                    case "xd" -> VBVPolytoneExpr.Val.number(xd);
                    case "yd" -> VBVPolytoneExpr.Val.number(yd);
                    case "zd" -> VBVPolytoneExpr.Val.number(zd);
                    case "roll" -> VBVPolytoneExpr.Val.number(roll);
                    case "custom" -> VBVPolytoneExpr.Val.number(custom);
                    case "size" -> VBVPolytoneExpr.Val.number(size);
                    case "alpha" -> VBVPolytoneExpr.Val.number(alpha);
                    case "red" -> VBVPolytoneExpr.Val.number(red);
                    case "green" -> VBVPolytoneExpr.Val.number(green);
                    case "blue" -> VBVPolytoneExpr.Val.number(blue);
                    case "biome" -> VBVPolytoneExpr.Val.string(biome());
                    case "skylight" -> VBVPolytoneExpr.Val.number(skyLight());
                    case "blocklight" -> VBVPolytoneExpr.Val.number(blockLight());
                    case "canseesky" -> VBVPolytoneExpr.Val.bool(canSeeSky());
                    case "inwater" -> VBVPolytoneExpr.Val.bool(inWater());
                    case "onground" -> VBVPolytoneExpr.Val.bool(false);
                    default -> VBVPolytoneExpr.Val.zero();
                };
            }
            if ("p".equals(token)) {
                return switch (key) {
                    case "x" -> VBVPolytoneExpr.Val.number(playerX());
                    case "y" -> VBVPolytoneExpr.Val.number(playerY());
                    case "z" -> VBVPolytoneExpr.Val.number(playerZ());
                    case "speedsq" -> VBVPolytoneExpr.Val.number(playerSpeedSquared());
                    case "onground" -> VBVPolytoneExpr.Val.bool(VBVPolytone.playerOnGround());
                    case "inwater" -> VBVPolytoneExpr.Val.bool(VBVPolytone.playerInWater());
                    default -> VBVPolytoneExpr.Val.zero();
                };
            }
            if ("g".equals(token) || "global".equals(token)) {
                return switch (key) {
                    case "rain" -> VBVPolytoneExpr.Val.number(level.getRainLevel(1.0F));
                    case "daytime" -> VBVPolytoneExpr.Val.number(level.getOverworldClockTime());
                    case "time" -> VBVPolytoneExpr.Val.number(level.getGameTime());
                    case "renderdistance" -> VBVPolytoneExpr.Val.number(renderDistance());
                    case "dimensiontype" -> VBVPolytoneExpr.Val.string(level.dimension().identifier().toString());
                    default -> VBVPolytoneExpr.Val.zero();
                };
            }
            if ("r".equals(token) || "random".equals(token)) {
                return switch (key) {
                    case "rand" -> {
                        if (args == null || args.isEmpty()) yield VBVPolytoneExpr.Val.number(random.nextDouble());
                        double min = args.get(0).number();
                        double max = args.size() > 1 ? args.get(1).number() : 1.0D;
                        yield VBVPolytoneExpr.Val.number(min + random.nextDouble() * (max - min));
                    }
                    case "gaussian" -> VBVPolytoneExpr.Val.number(random.nextGaussian());
                    default -> VBVPolytoneExpr.Val.zero();
                };
            }
            return super.member(target, name, args);
        }

        @Override
        public void setMember(VBVPolytoneExpr.Val target, String name, List<VBVPolytoneExpr.Val> args, VBVPolytoneExpr.Val value) {
            if (target == null || !"o".equals(target.objectToken()) || value == null) return;
            String key = name == null ? "" : name.trim().toLowerCase(Locale.ROOT);
            switch (key) {
                case "custom" -> custom = value.number();
                case "roll" -> roll = value.number();
                case "size" -> size = value.number();
                case "alpha" -> alpha = value.number();
                case "red" -> red = value.number();
                case "green" -> green = value.number();
                case "blue" -> blue = value.number();
                case "xd" -> xd = value.number();
                case "yd" -> yd = value.number();
                case "zd" -> zd = value.number();
                default -> {
                }
            }
        }

        private String biome() {
            return level.getBiome(BlockPos.containing(x, y, z)).unwrapKey()
                .map(key -> key.identifier().toString()).orElse("");
        }

        private int skyLight() {
            BlockPos pos = BlockPos.containing(x, y, z);
            return level.hasChunkAt(pos) ? level.getBrightness(LightLayer.SKY, pos) : 15;
        }

        private int blockLight() {
            BlockPos pos = BlockPos.containing(x, y, z);
            return level.hasChunkAt(pos) ? level.getBrightness(LightLayer.BLOCK, pos) : 0;
        }

        private boolean canSeeSky() {
            return level.canSeeSky(BlockPos.containing(x, y, z));
        }

        private boolean inWater() {
            BlockPos pos = BlockPos.containing(x, y, z);
            return level.hasChunkAt(pos) && !level.getFluidState(pos).isEmpty();
        }

        private double distanceSquared() {
            double px = playerX();
            double py = playerY();
            double pz = playerZ();
            double dx = x - px;
            double dy = y - py;
            double dz = z - pz;
            return dx * dx + dy * dy + dz * dz;
        }

        private double playerX() {
            return VBVPolytone.playerX();
        }

        private double playerY() {
            return VBVPolytone.playerY();
        }

        private double playerZ() {
            return VBVPolytone.playerZ();
        }

        private double playerSpeedSquared() {
            return VBVPolytone.playerSpeedSquared();
        }

        private double renderDistance() {
            return VBVPolytone.renderDistance();
        }
    }
}

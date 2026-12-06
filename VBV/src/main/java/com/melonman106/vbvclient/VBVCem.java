package com.melonman106.vbvclient;

import com.google.gson.JsonObject;
import com.mojang.blaze3d.vertex.PoseStack;
import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import java.io.BufferedReader;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import net.minecraft.client.model.Model;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.model.geom.PartPose;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.CubeListBuilder;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.geom.builders.MeshDefinition;
import net.minecraft.client.model.geom.builders.PartDefinition;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.core.Direction;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.GsonHelper;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.npc.villager.Villager;

/**
 * OptiFine-style custom entity models: a resource pack can ship {@code optifine/cem/<entity>.jem}
 * (and {@code .jpm} part files) to replace the model of an entity, including its animation formulas
 * (this is what the "Fresh Animations" pack is made of).
 *
 * <p>How a model is put together follows the OptiFine format as implemented by Entity Model
 * Features (LGPL-3.0, https://github.com/Traben-0/Entity_Model_Features, used as a behavioural
 * reference only): every top-level JEM part is attached as a child of the vanilla part it names; unless
 * it says {@code attach} the vanilla boxes of that part are removed and the vanilla child parts the
 * pack does not mention are hidden. Submodels become child parts. Custom UV boxes only draw the faces
 * they give UVs for. After the vanilla model has posed itself, the pack's animation lines run and write into the
 * parts ({@link VBVCemRig}).</p>
 *
 * <p>Models are read from {@code optifine/cem/} and from {@code emf/cem/} (the folder Entity Model Features
 * packs such as the Fresh Animations Player Add-on use). Besides each entity's main model, cape layers
 * ({@code player_cape.jem}) and armor layers ({@code player_inner_armor.jem} for leggings,
 * {@code player_outer_armor.jem} for helmet, chestplate and boots, and the generic {@code helmet.jem},
 * {@code chestplate.jem}, {@code leggings.jem}, {@code boots.jem}) are baked from their own jems.</p>
 *
 * <p>Randomised CEM variants are read from {@code <entity>.properties} (and the alternatives
 * {@code <entity>2.jem}, {@code <entity>3.jem} ...). All variants of one entity are baked into one
 * model and the matching one is shown per entity; {@code rule_index} is passed to its animations.
 * {@code models.N}, {@code textures.N} / {@code skins.N}, {@code weights.N}, {@code name.N},
 * {@code biomes.N}, {@code heights.N} and {@code health.N} are read; {@code nbt.N} and
 * {@code blocks.N} cannot be evaluated and never match. Random entity textures need the entity-aware
 * texture call described on {@link #textureFor(Object, Identifier)}; without it the base texture is
 * used. Per-part textures, sprites, leash and shadow settings, first-person hand models, and any
 * animation input the game cannot provide (it reads as 0) are still ignored.</p>
 *
 * <p>The hooks are {@code EntityModelSet.bakeLayer}, {@code EntityRenderDispatcher.onResourceManagerReload},
 * {@code TextureManager.getTexture}, {@code ModelFeatureRenderer.prepareModel} and, for per-entity
 * random textures, {@code LivingEntityRenderer.getRenderType} (see patch_cem_hooks.py). Anything
 * unexpected switches that model back to the vanilla one and logs why.</p>
 */
public final class VBVCem {
    private static final String LOG = "[VBV CEM] ";
    /** Where a pack may keep its models: OptiFine's folder first, then the Entity Model Features one. */
    private static final String[] CEM_DIRS = {"optifine/cem/", "emf/cem/"};
    private static final long FRAME_GAP_NANOS = 4_000_000L;

    /** Vanilla default texture of each entity whose renderer uses a single fixed texture. */
    private static final Map<String, String> VANILLA_TEXTURES = new HashMap<>();

    static {
        VANILLA_TEXTURES.put("armor_stand", "textures/entity/armorstand/armorstand.png");
        VANILLA_TEXTURES.put("creeper", "textures/entity/creeper/creeper.png");
        VANILLA_TEXTURES.put("skeleton", "textures/entity/skeleton/skeleton.png");
        VANILLA_TEXTURES.put("enderman", "textures/entity/enderman/enderman.png");
        VANILLA_TEXTURES.put("spider", "textures/entity/spider/spider.png");
        VANILLA_TEXTURES.put("iron_golem", "textures/entity/iron_golem/iron_golem.png");
        VANILLA_TEXTURES.put("snow_golem", "textures/entity/snow_golem/snow_golem.png");
        VANILLA_TEXTURES.put("blaze", "textures/entity/blaze/blaze.png");
        VANILLA_TEXTURES.put("villager", "textures/entity/villager/villager.png");
        VANILLA_TEXTURES.put("witch", "textures/entity/witch/witch.png");
        VANILLA_TEXTURES.put("silverfish", "textures/entity/silverfish/silverfish.png");
        VANILLA_TEXTURES.put("endermite", "textures/entity/endermite/endermite.png");
        VANILLA_TEXTURES.put("phantom", "textures/entity/phantom/phantom.png");
        VANILLA_TEXTURES.put("bat", "textures/entity/bat/bat.png");
        VANILLA_TEXTURES.put("sheep", "textures/entity/sheep/sheep.png");
    }

    private static boolean enabled = true;
    private static boolean animations = true;
    /**
     * Entities farther than this many blocks keep the model's rest pose instead of running the pack's
     * animation formulas (0 = animate every entity). At 48+ blocks an entity is a few pixels tall, and
     * the formulas are the expensive part of a Fresh Animations frame.
     */
    private static int animationRange = 48;
    private static final int[] RANGE_STEPS = {96, 64, 48, 32, 24, 16};
    /** Per-frame cost of the animation formulas, only measured while the FPS meter is on. */
    private static long statNanos;
    private static int statRuns;
    private static int statFar;
    /** Rigs that were skipped this frame and had their last pose put back instead. */
    private static int statTiered;
    private static VBVCemRig lastRig;
    private static String[] lastFollow;
    private static ModelPart lastRoot;
    private static ResourceManager manager;
    /** Entity name -> parsed model, or null when the pack has none (so the lookup happens once). */
    private static final Map<String, VBVCemJem> models = new HashMap<>();
    private static final Map<Identifier, Identifier> redirects = new HashMap<>();
    private static final Set<String> reported = new HashSet<>();
    /** Baked root part -> its animation rig. */
    private static final Map<ModelPart, VBVCemRig> rigs = new IdentityHashMap<>();
    /** Animation variables, one store per entity family (the player and its armor, cape and elytra share one). */
    private static final Map<String, VBVCemRig.VarStore> stores = new HashMap<>();
    /** How many alternative models (<entity>2.jem ...) one entity type may load. */
    private static final int MAX_VARIANTS = 16;
    /** Parsed <entity>.properties rules, or null when the pack has none. */
    private static final Map<String, VBVCemVariants.Set> variantRules = new HashMap<>();
    private static final Map<String, List<VBVCemJem>> variantModelsByName = new HashMap<>();
    /** A baked main model that contains several random CEM variants and shows one per entity. */
    private static final Map<ModelPart, VariantSet> variantModels = new IdentityHashMap<>();
    /** Vanilla texture -> the random texture variants that can replace it (for the texture hook). */
    private static final Map<Identifier, TextureVariants> textureVariants = new HashMap<>();

    /** The humanoid top-level parts every layer model can take over from an animated main model. */
    private static final String[] BODY_PARTS = {"head", "body", "right_arm", "left_arm", "right_leg", "left_leg", "waist"};
    /**
     * The top-level part names whose pose is remembered and handed to layer models: {@link #BODY_PARTS} plus
     * the top-level vanilla parts every bound .jem replaces (a sheep's legs, a horse's neck ...). Without
     * the extras a quadruped's wool, saddle or armor would follow only its head and body and its legs
     * would swing in the vanilla walk while the pack's own legs do something else. It is filled while the
     * models are baked, so it is complete before the first frame and stays the same length until the next
     * reload (the pose arrays are sized from it).
     */
    private static final List<String> trackedParts = new ArrayList<>(Arrays.asList(BODY_PARTS));
    private static final int MAX_TRACKED_PARTS = 40;
    /** x, y, z, xRot, yRot, zRot, xScale, yScale, zScale. */
    private static final int POSE_STRIDE = 9;
    private static final int POSE_LIMIT = 512;

    /**
     * The pose of the animated main model of each entity, keyed by entity id.
     *
     * <p>It cannot be a single "model animated last": the feature renderer batches its submissions by
     * render type, so every entity's body is prepared before any armor, cape or wool layer, and the one
     * baked model's parts then hold whichever body happened to be drawn last. An armor layer looking at
     * that received the wrong entity's pose (or none at all) and stayed in the rest pose while the
     * pack's player model walked. Keying by entity gives every layer its own wearer, and holding the
     * pose until the next frame means an armor batch prepared before the bodies still finds last
     * frame's pose instead of another player's.</p>
     */
    private static final Int2ObjectOpenHashMap<float[]> poses = new Int2ObjectOpenHashMap<>();
    private static final ArrayDeque<float[]> posePool = new ArrayDeque<>();

    /**
     * Layer models of the pack (wool, saddle, ...) that have no animation lines of their own: each takes
     * over the pose of its entity's animated main model, the way the vanilla layer would have followed
     * the vanilla model. The value is the names of the top-level parts to copy.
     */
    private static final Map<ModelPart, String[]> followers = new IdentityHashMap<>();

    private static long lastCall;
    private static long frameStart;
    private static int frameCounter;
    private static float frameTime = 0.016F;

    private VBVCem() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static void toggle() {
        enabled = !enabled;
    }

    public static boolean isAnimationsEnabled() {
        return animations;
    }

    public static void setAnimationsEnabled(boolean value) {
        animations = value;
    }

    public static void toggleAnimations() {
        animations = !animations;
    }

    /** Blocks beyond which entities are not animated; 0 means no limit. */
    public static int animationRange() {
        return animationRange;
    }

    public static void setAnimationRange(int blocks) {
        animationRange = blocks <= 0 ? 0 : Math.max(8, Math.min(512, blocks));
    }

    /** OFF, then ALWAYS, then 96 / 64 / 48 / 32 / 24 / 16 blocks, then OFF again. */
    public static void cycleAnimations() {
        int state = 0; // 0 = off, 1 = always, 2.. = RANGE_STEPS[state - 2]
        if (animations) {
            state = 1;
            if (animationRange > 0) {
                state = 2;
                for (int i = 0; i < RANGE_STEPS.length; i++) {
                    if (RANGE_STEPS[i] >= animationRange) {
                        state = 2 + i;
                    }
                }
            }
        }
        state = (state + 1) % (RANGE_STEPS.length + 2);
        animations = state != 0;
        animationRange = state >= 2 ? RANGE_STEPS[state - 2] : 0;
    }

    public static String animationsLabel() {
        if (!animations) {
            return "OFF";
        }
        return animationRange == 0 ? "ALWAYS" : animationRange + " blocks";
    }

    /** Resets and returns {runs, far-skipped, nanoseconds} since the last call; used by the FPS meter. */
    public static long[] drainStats() {
        long[] out = {statRuns, statFar, statNanos, statTiered};
        statRuns = 0;
        statFar = 0;
        statNanos = 0L;
        statTiered = 0;
        return out;
    }

    /**
     * What this client actually picked up from the resource packs, for the Diagnostics screen. It
     * answers the three questions a look at a mob cannot: was a model found, was it baked, and are
     * the armor and cape layers following it.
     */
    public static String diagnostics() {
        return "Custom models: " + (enabled ? "ON" : "OFF") + " | animations " + animationsLabel()
            + "\nEntity models found: " + models.size() + " | baked rigs: " + rigs.size()
            + " | variant models: " + variantModels.size() + " | texture sets: " + textureVariants.size()
            + " | layer followers: " + followers.size() + " | remembered poses: " + poses.size()
            + "\nResource manager: " + (manager != null ? "ready" : "not set (no pack scanned yet)");
    }

    /** Called at the start of every entity renderer rebuild (resource reload). */
    public static void reload(ResourceManager resourceManager) {
        manager = resourceManager;
        models.clear();
        redirects.clear();
        reported.clear();
        variantRules.clear();
        variantModelsByName.clear();
        variantModels.clear();
        textureVariants.clear();
        rigs.clear();
        followers.clear();
        stores.clear();
        poses.clear();
        posePool.clear();
        trackedParts.clear();
        trackedParts.addAll(Arrays.asList(BODY_PARTS));
        lastRoot = null;
        lastRig = null;
        lastFollow = null;
        if (enabled) {
            loadRandomTextures();
        }
    }

    /** Called by {@code TextureManager.getTexture}; maps a vanilla entity texture to the pack's JEM texture. */
    public static Identifier redirect(Identifier id) {
        if (redirects.isEmpty()) {
            return id;
        }
        Identifier target = redirects.get(id);
        return target != null ? target : id;
    }

    /**
     * The texture an entity should use when random entity textures or per-variant CEM textures are
     * configured. It is entity-aware, so it must be called while the render state is known:
     * {@code LivingEntityRenderer.getRenderType} is the natural place (see the CEM patch). Without
     * that call the base texture is used for every entity, which is what this port did before.
     */
    public static Identifier textureFor(Object state, Identifier vanilla) {
        if (!enabled || textureVariants.isEmpty() || vanilla == null) return vanilla;
        TextureVariants variants = textureVariants.get(vanilla);
        if (variants == null) return vanilla;
        try {
            Identifier picked = variants.textureFor(state);
            return picked != null ? picked : vanilla;
        } catch (Throwable ignored) {
            return vanilla;
        }
    }

    /** Called by {@code EntityModelSet.bakeLayer} in place of {@code layer.bakeRoot()}. */
    public static ModelPart bake(ModelLayerLocation id, LayerDefinition layer) {
        if (enabled && manager != null) {
            String name = null;
            try {
                String[] candidates = entityNames(id);
                if (candidates != null) {
                    for (String candidate : candidates) {
                        name = candidate;
                        VBVCemJem jem = modelFor(candidate);
                        if (jem != null && !jem.parts.isEmpty()) {
                            boolean followMain = !"main".equals(id.layer());
                            // Randomised CEM models are baked together and one variant is shown per
                            // entity. Layer models (armor, cape, wool) keep the single-model path.
                            if (!followMain) {
                                VariantPlan plan = variantPlan(candidate, jem);
                                if (plan != null) {
                                    return bakeVariants(candidate, plan, layer);
                                }
                            }
                            return bakeWith(candidate, jem, layer, followMain);
                        }
                    }
                }
            } catch (Throwable error) {
                // One broken pack model must not take the other entities down: fall back to the
                // vanilla model for this entity only and remember not to retry it this reload.
                if (name != null) {
                    models.put(name, null);
                    String vanilla = VANILLA_TEXTURES.get(name);
                    if (vanilla != null) {
                        redirects.remove(Identifier.withDefaultNamespace(vanilla));
                    }
                }
                System.err.println(LOG + "ignored the custom model for " + name + ": " + error);
            }
        }
        ModelPart vanilla = layer.bakeRoot();
        if (enabled && !"main".equals(id.layer())) {
            // A vanilla layer model (armor, cape, wool ...) has no pack model of its own, but it still
            // belongs to an entity whose body the pack animates, so it copies that animated pose.
            followers.put(vanilla, BODY_PARTS);
        }
        return vanilla;
    }

    /**
     * Called by {@code ModelFeatureRenderer.prepareModel} right after the model posed itself for an
     * entity: runs the pack's animation lines for that model, if it has any.
     */
    public static void animate(Model<?> model, Object state) {
        try {
            animateInner(model, state);
        } catch (Throwable error) {
            // A CEM variant or animation error must not abort the model submit and black the world.
            System.err.println(LOG + "stopped one model animation after an error: " + error);
        }
    }

    private static void animateInner(Model<?> model, Object state) {
        if (!enabled) {
            return;
        }
        // Randomised CEM models share one baked root and show the variant that matches this entity.
        // This runs even with animations off: a variant must still be the one the pack picked.
        ModelPart root = model.root();
        VariantSet variantSet = variantModels.get(root);
        Variant variant = variantSet == null ? null : variantSet.select(state);
        if (variantSet != null) {
            variantSet.apply(variant);
        }
        if (!animations) {
            return;
        }
        if (variant == null && rigs.isEmpty()) {
            return;
        }
        // Consecutive entities are usually the same type, so remember the last model -> rig answer.
        VBVCemRig rig;
        int ruleIndex = 0;
        if (variant != null) {
            rig = variant.rig;
            ruleIndex = variant.rule;
        } else if (root == lastRoot) {
            rig = lastRig;
        } else {
            rig = rigs.get(root);
            lastFollow = rig == null && !followers.isEmpty() ? followers.get(root) : null;
            lastRoot = root;
            lastRig = rig;
        }
        if (rig == null) {
            // A layer model (armor, cape, wool ...) with no animation lines of its own follows the pose
            // its entity's animated body was given, the way the vanilla layer followed the vanilla model.
            // A variant with no animation lines simply keeps the vanilla pose its custom parts inherit.
            if (variant == null && lastFollow != null) {
                applyPose(state, root);
            }
            return;
        }
        if (rig.broken) {
            return;
        }
        boolean measure = VBVPerf.isMeter();
        if (animationRange > 0 && state instanceof EntityRenderState
            && ((EntityRenderState) state).distanceToCameraSq > (double) animationRange * animationRange) {
            if (measure) {
                statFar++;
            }
            return;
        }
        // Beyond a few blocks an animated rig costs the same as one next to the camera but covers a
        // fraction of the pixels. Those rigs run every second (or third) frame instead, and the pose
        // they produced last time is put back on the skipped frames, so nothing snaps to the vanilla
        // rest pose in between.
        int tier = 1;
        int entityId = -1;
        if (state instanceof EntityRenderState) {
            EntityRenderState renderState = (EntityRenderState) state;
            if (renderState.vbvEntity != null) {
                entityId = renderState.vbvEntity.getId();
                double distanceSq = renderState.distanceToCameraSq;
                tier = distanceSq <= 24.0 * 24.0 ? 1 : (distanceSq <= 48.0 * 48.0 ? 2 : 3);
            }
        }
        if (tier > 1 && entityId >= 0 && Math.floorMod(frameCounter + entityId, tier) != 0 && rig.restorePose()) {
            if (measure) {
                statTiered++;
            }
            return;
        }
        try {
            long now = System.nanoTime();
            if (now - lastCall > FRAME_GAP_NANOS) {
                frameCounter++;
                float seconds = frameStart == 0L ? 0.016F : (now - frameStart) / 1.0e9F;
                frameTime = Math.max(0.001F, Math.min(0.25F, seconds));
                frameStart = now;
            }
            lastCall = now;
            if (rig.armor || rig.layer) {
                // Take the wearer's animated pose first, then let the pack's own layer lines refine it.
                applyPose(state, root);
            }
            rig.fill(state, frameTime, frameCounter);
            rig.setRuleIndex(ruleIndex);
            rig.run();
            if (tier > 1) {
                rig.snapshotPose();
            }
            if (!rig.armor && !rig.layer) {
                rememberPose(state, root);
            }
            if (measure) {
                statRuns++;
                statNanos += System.nanoTime() - now;
            }
        } catch (Throwable error) {
            rig.broken = true;
            System.err.println(LOG + "stopped the animations of one model after an error: " + error);
        }
    }

    /** Stores the pose a main model has just been animated into, for the armor and layers of its entity. */
    private static void rememberPose(Object state, ModelPart root) {
        if (!(state instanceof EntityRenderState)) {
            return;
        }
        EntityRenderState renderState = (EntityRenderState) state;
        if (renderState.vbvEntity == null) {
            return;
        }
        int id = renderState.vbvEntity.getId();
        int length = poseLength();
        float[] pose = poses.get(id);
        if (pose == null || pose.length != length) {
            // Missing, or taken before another model added a tracked part: start a fresh array.
            if (pose == null && poses.size() >= POSE_LIMIT) {
                prunePoses();
            }
            pose = posePool.isEmpty() ? null : posePool.poll();
            if (pose == null || pose.length != length) {
                pose = new float[length];
            }
            poses.put(id, pose);
        }
        int i = 0;
        for (int slot = 0, slots = trackedParts.size(); slot < slots; slot++) {
            String name = trackedParts.get(slot);
            ModelPart part = root.hasChild(name) ? root.getChild(name) : null;
            if (part == null) {
                // This model does not have the part (an armor mesh only carries its own slot's parts).
                for (int field = 0; field < POSE_STRIDE; field++) {
                    pose[i + field] = Float.NaN;
                }
            } else {
                pose[i] = part.x;
                pose[i + 1] = part.y;
                pose[i + 2] = part.z;
                pose[i + 3] = part.xRot;
                pose[i + 4] = part.yRot;
                pose[i + 5] = part.zRot;
                pose[i + 6] = part.xScale;
                pose[i + 7] = part.yScale;
                pose[i + 8] = part.zScale;
            }
            i += POSE_STRIDE;
        }
        pose[pose.length - 1] = frameCounter;
    }

    /**
     * Gives a layer model the pose its entity's animated body had, on the parts both models share: an
     * armor layer's own vanilla pose would ignore the pack's limb animations.
     */
    private static void applyPose(Object state, ModelPart root) {
        if (poses.isEmpty() || !(state instanceof EntityRenderState)) {
            return;
        }
        EntityRenderState renderState = (EntityRenderState) state;
        if (renderState.vbvEntity == null) {
            return;
        }
        float[] pose = poses.get(renderState.vbvEntity.getId());
        if (pose == null) {
            return;
        }
        int i = 0;
        for (int slot = 0, slots = Math.min(trackedParts.size(), (pose.length - 1) / POSE_STRIDE); slot < slots; slot++) {
            String name = trackedParts.get(slot);
            ModelPart part = root.hasChild(name) ? root.getChild(name) : null;
            if (part != null && Float.isFinite(pose[i])) {
                part.x = pose[i];
                part.y = pose[i + 1];
                part.z = pose[i + 2];
                part.xRot = pose[i + 3];
                part.yRot = pose[i + 4];
                part.zRot = pose[i + 5];
                part.xScale = pose[i + 6];
                part.yScale = pose[i + 7];
                part.zScale = pose[i + 8];
            }
            i += POSE_STRIDE;
        }
    }

    /** Length of one remembered pose: nine values per tracked part, plus the frame it was taken in. */
    private static int poseLength() {
        return trackedParts.size() * POSE_STRIDE + 1;
    }

    /** Adds the top-level vanilla parts a bound .jem replaces to the poses that are remembered and followed. */
    private static void trackParts(Collection<List<String>> vanillaPaths) {
        for (List<String> path : vanillaPaths) {
            if (path.isEmpty()) {
                continue;
            }
            String top = path.get(0);
            if (trackedParts.size() < MAX_TRACKED_PARTS && !trackedParts.contains(top)) {
                trackedParts.add(top);
            }
        }
    }

    /** Forgets entities that have not been drawn for a few frames and reuses their arrays. */
    private static void prunePoses() {
        var entries = poses.int2ObjectEntrySet().iterator();
        while (entries.hasNext()) {
            var entry = entries.next();
            float[] pose = entry.getValue();
            // Poses of far entities are refreshed every few frames, so they have to outlive a couple
            // of frames or a layer would find nothing to follow.
            if (pose[pose.length - 1] < frameCounter - 4) {
                entries.remove();
                if (posePool.size() < 64) {
                    posePool.add(pose);
                }
            }
        }
    }

    /**
     * The jem names that can model a layer, best first: the main layer of a model is the entity itself,
     * its cape layer is {@code <entity>_cape}, and its armor layers are {@code <entity>_inner_armor}
     * (leggings) or {@code <entity>_outer_armor} (helmet, chestplate, boots), then the generic
     * {@code <slot>} and {@code inner_armor} / {@code outer_armor} names. Every other layer (sheep wool,
     * saddles, horse armor ...) is {@code <entity>_<layer>}.
     */
    private static String[] entityNames(ModelLayerLocation id) {
        if (!"minecraft".equals(id.model().getNamespace())) {
            return null;
        }
        String model = id.model().getPath();
        String layer = id.layer();
        switch (layer) {
            case "main":
                return new String[] {model};
            case "cape":
                return new String[] {model + "_cape"};
            case "helmet":
            case "chestplate":
            case "boots":
                return new String[] {model + "_outer_armor", layer, "outer_armor"};
            case "leggings":
                return new String[] {model + "_inner_armor", layer, "inner_armor"};
            default:
                // Any other layer of a model (sheep wool, saddles, horse armor ...) is <model>_<layer>.
                return new String[] {model + "_" + layer};
        }
    }

    /** Models that animate the same entity share their variables: the player, its armor, cape and elytra. */
    private static String familyOf(String name) {
        String family = name;
        for (String suffix : new String[] {"_inner_armor", "_outer_armor", "_cape", "_wool_undercoat", "_wool", "_saddle", "_armor", "_decor"}) {
            if (family.endsWith(suffix)) {
                family = family.substring(0, family.length() - suffix.length());
            }
        }
        if (family.endsWith("_slim")) {
            family = family.substring(0, family.length() - "_slim".length());
        }
        return "elytra".equals(family) ? "player" : family;
    }

    private static VBVCemRig.VarStore storeFor(String name) {
        String family = familyOf(name);
        VBVCemRig.VarStore store = stores.get(family);
        if (store == null) {
            store = new VBVCemRig.VarStore();
            stores.put(family, store);
        }
        return store;
    }

    private static VBVCemJem modelFor(String name) {
        if (models.containsKey(name)) {
            return models.get(name);
        }
        VBVCemJem model = null;
        JsonObject json = readCem(name + ".jem");
        if (json != null) {
            try {
                model = VBVCemJem.parse(json, VBVCem::loadJpm);
                if (model.texW <= 0 || model.texH <= 0) {
                    System.out.println(LOG + name + ".jem has no textureSize and is ignored");
                    model = null;
                }
            } catch (RuntimeException error) {
                System.err.println(LOG + name + ".jem could not be parsed and is ignored: " + error);
                model = null;
            }
        }
        models.put(name, model);
        if (model != null) {
            registerTexture(name, model);
        }
        return model;
    }

    private static JsonObject loadJpm(String reference) {
        String ref = reference.trim();
        if (ref.startsWith("./")) {
            ref = ref.substring(2);
        }
        if (!ref.endsWith(".jpm")) {
            ref = ref + ".jpm";
        }
        if (ref.startsWith("optifine/") || ref.startsWith("emf/")) {
            return readJson(ref);
        }
        return readCem(ref);
    }

    /** Reads a pack file from the first of the cem folders that has it. */
    private static JsonObject readCem(String relative) {
        for (String dir : CEM_DIRS) {
            JsonObject json = readJson(dir + relative);
            if (json != null) {
                return json;
            }
        }
        return null;
    }

    private static JsonObject readJson(String path) {
        Optional<Resource> resource = manager.getResource(Identifier.withDefaultNamespace(path));
        if (resource.isEmpty()) {
            return null;
        }
        try (BufferedReader reader = resource.get().openAsReader()) {
            return GsonHelper.parse(reader);
        } catch (Exception error) {
            System.err.println(LOG + path + " could not be read: " + error);
            return null;
        }
    }

    /** The entity's vanilla texture; conventional path for entities not in the table. */
    private static String vanillaTexturePath(String name) {
        String known = VANILLA_TEXTURES.get(name);
        return known != null ? known : "textures/entity/" + name + "/" + name + ".png";
    }

    /** The texture a .jem names, resolved against the pack; null when it does not name one. */
    private static Identifier resolveTexture(String name, VBVCemJem model) {
        if (model == null || model.texture == null) {
            return null;
        }
        String texture = model.texture.trim();
        if (texture.isEmpty()) {
            return null;
        }
        Identifier custom;
        try {
            if (texture.indexOf(':') >= 0) {
                custom = Identifier.parse(texture);
            } else if (texture.startsWith("./") || texture.indexOf('/') < 0) {
                String relative = texture.startsWith("./") ? texture.substring(2) : texture;
                if (!relative.endsWith(".png")) {
                    relative = relative + ".png";
                }
                custom = Identifier.withDefaultNamespace(CEM_DIRS[0] + relative);
                for (String dir : CEM_DIRS) {
                    Identifier candidate = Identifier.withDefaultNamespace(dir + relative);
                    if (manager.getResource(candidate).isPresent()) {
                        custom = candidate;
                        break;
                    }
                }
            } else {
                custom = Identifier.withDefaultNamespace(texture);
            }
            if (!custom.getPath().endsWith(".png")) {
                custom = custom.withPath(custom.getPath() + ".png");
            }
        } catch (RuntimeException error) {
            return null;
        }
        if (manager.getResource(custom).isEmpty()) {
            report("texture-" + name, "texture " + custom + " named by " + name + ".jem was not found; keeping the vanilla texture");
            return null;
        }
        return custom;
    }

    private static void registerTexture(String name, VBVCemJem model) {
        String vanilla = VANILLA_TEXTURES.get(name);
        if (vanilla == null || model.texture == null) {
            return;
        }
        Identifier custom = resolveTexture(name, model);
        if (custom == null) {
            return;
        }
        redirects.put(Identifier.withDefaultNamespace(vanilla), custom);
        System.out.println(LOG + name + ": texture " + vanilla + " -> " + custom);
    }

    // ---------------------------------------------------------------------------------------
    // Randomised variants
    // ---------------------------------------------------------------------------------------

    /**
     * Random entity textures that are not part of a CEM model, e.g.
     * {@code optifine/random/entity/creeper/creeper.properties} with {@code creeper2.png} next to it.
     * They are listed here for the entity-aware texture call; the base texture is used until that
     * call is installed.
     */
    private static void loadRandomTextures() {
        try {
            Map<Identifier, Resource> files = manager.listResources("optifine/random",
                id -> id.getPath().endsWith(".properties"));
            for (Map.Entry<Identifier, Resource> entry : files.entrySet()) {
                String path = entry.getKey().getPath();
                if (!path.startsWith("optifine/random/") || !path.endsWith(".properties")) continue;
                String relative = path.substring("optifine/random/".length(), path.length() - ".properties".length());
                String vanilla = "textures/" + relative + ".png";
                String text = readText(entry.getValue());
                if (text == null) continue;
                VBVCemVariants.Set rules = VBVCemVariants.parse(path, text);
                if (rules.note != null) {
                    report("random-" + path, path + ": " + rules.note);
                }
                textureVariants.putIfAbsent(Identifier.withDefaultNamespace(vanilla),
                    new TextureVariants(relative, rules, vanilla));
            }
        } catch (Throwable error) {
            System.err.println(LOG + "random entity textures could not be listed: " + error);
        }
    }

    private static String readText(Resource resource) {
        try (java.io.InputStream stream = resource.open()) {
            byte[] bytes = readLimited(stream);
            if (bytes.length > VBVCemVariants.MAX_PROPERTIES_BYTES) {
                return new String(bytes, 0, VBVCemVariants.MAX_PROPERTIES_BYTES, java.nio.charset.StandardCharsets.UTF_8);
            }
            return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception error) {
            return null;
        }
    }

    /** Bounded read; TeaVM's InputStream has no readNBytes in every runtime. */
    private static byte[] readLimited(java.io.InputStream stream) {
        byte[] bytes = new byte[VBVCemVariants.MAX_PROPERTIES_BYTES + 1];
        int total = 0;
        try {
            while (total < bytes.length) {
                int read = stream.read(bytes, total, bytes.length - total);
                if (read < 0) break;
                total += read;
            }
        } catch (Exception ignored) {
            return new byte[0];
        }
        return total == bytes.length ? bytes : Arrays.copyOf(bytes, total);
    }

    /** Reads {@code <entity>.properties} next to the model, if the pack has one. */
    private static VBVCemVariants.Set rulesFor(String name) {
        if (variantRules.containsKey(name)) {
            return variantRules.get(name);
        }
        String text = readCemText(name + ".properties");
        VBVCemVariants.Set rules = text == null ? null : VBVCemVariants.parse(name + ".properties", text);
        variantRules.put(name, rules);
        if (rules != null && rules.note != null) {
            report("variants-" + name, name + ".properties: " + rules.note);
        }
        return rules;
    }

    /** Loads {@code <entity>.jem}, {@code <entity>2.jem}, ...; null entries keep the indices aligned. */
    private static List<VBVCemJem> loadAlternatives(String name, VBVCemJem base) {
        List<VBVCemJem> cached = variantModelsByName.get(name);
        if (cached != null) {
            return cached;
        }
        List<VBVCemJem> jems = new ArrayList<>();
        jems.add(base);
        for (int index = 2; index <= MAX_VARIANTS; index++) {
            JsonObject json = readCem(name + index + ".jem");
            if (json == null) {
                break;
            }
            VBVCemJem jem = parseJem(name + index, json);
            if (jem != null && (jem.texW != base.texW || jem.texH != base.texH)) {
                report("variant-size-" + name + "-" + index,
                    name + index + ".jem uses a different textureSize; that variant is skipped");
                jem = null;
            }
            jems.add(jem);
        }
        variantModelsByName.put(name, jems);
        if (jems.size() > 1) {
            int usable = 0;
            for (VBVCemJem jem : jems) if (jem != null) usable++;
            System.out.println(LOG + name + ": " + usable + " random model variant(s) loaded");
        }
        return jems;
    }

    private static VBVCemJem parseJem(String name, JsonObject json) {
        try {
            VBVCemJem jem = VBVCemJem.parse(json, VBVCem::loadJpm);
            if (jem.texW <= 0 || jem.texH <= 0) {
                report("variant-size-" + name, name + ".jem has no textureSize and is ignored");
                return null;
            }
            return jem;
        } catch (RuntimeException error) {
            System.err.println(LOG + name + ".jem could not be parsed and is ignored: " + error);
            return null;
        }
    }

    /**
     * Builds the variant model when alternatives or rules exist, and registers the texture-only
     * variant set in all cases. A null result means the existing single-model path applies.
     */
    private static VariantPlan variantPlan(String name, VBVCemJem base) {
        VBVCemVariants.Set rules = rulesFor(name);
        List<VBVCemJem> jems = loadAlternatives(name, base);
        int modelCount = jems.size();
        if (rules != null) {
            for (VBVCemVariants.Rule rule : rules.rules) {
                for (int index : rule.models) modelCount = Math.max(modelCount, index);
            }
        }
        String vanillaPath = vanillaTexturePath(name);
        Identifier vanilla = Identifier.withDefaultNamespace(vanillaPath);
        if (manager.getResource(vanilla).isPresent()
            && (jems.size() > 1 || (rules != null && rules.hasTextures()))) {
            textureVariants.put(vanilla, new TextureVariants(name, jems, rules));
        }
        if (jems.size() <= 1 && (rules == null || !rules.hasModels())) {
            return null;
        }
        if (modelCount > MAX_VARIANTS) {
            report("variant-limit-" + name, name + " has more than " + MAX_VARIANTS + " variants; the highest indices are ignored");
            modelCount = MAX_VARIANTS;
        }
        return new VariantPlan(jems, modelCount, rules, base.texW, base.texH);
    }

    /** Reads a text file from the first CEM folder that has it, with a hard size limit. */
    private static String readCemText(String relative) {
        for (String dir : CEM_DIRS) {
            Identifier id = Identifier.withDefaultNamespace(dir + relative);
            Optional<Resource> resource = manager.getResource(id);
            if (resource.isEmpty()) continue;
            try (java.io.InputStream stream = resource.get().open()) {
                byte[] bytes = readLimited(stream);
                if (bytes.length > VBVCemVariants.MAX_PROPERTIES_BYTES) {
                    report("variant-size-" + relative, relative + " is larger than 1 MiB; it was truncated");
                    return new String(bytes, 0, VBVCemVariants.MAX_PROPERTIES_BYTES, java.nio.charset.StandardCharsets.UTF_8);
                }
                return new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception error) {
                System.err.println(LOG + id + " could not be read: " + error);
                return null;
            }
        }
        return null;
    }

    private static VBVCemVariants.Subject subject(Object state) {
        VBVCemVariants.Subject subject = new VBVCemVariants.Subject();
        if (!(state instanceof EntityRenderState renderState) || renderState.vbvEntity == null) {
            return subject;
        }
        Entity entity = renderState.vbvEntity;
        subject.y = entity.getY();
        if (entity.getCustomName() != null) {
            subject.name = entity.getCustomName().getString();
        }
        try {
            subject.biome = entity.level().getBiome(entity.blockPosition()).unwrapKey()
                .map(key -> key.identifier().toString()).orElse("");
        } catch (Throwable ignored) {
        }
        if (entity instanceof LivingEntity living) {
            subject.health = living.getHealth();
            subject.hasBaby = true;
            subject.baby = living.isBaby();
        }
        if (entity instanceof Villager villager) {
            try {
                subject.profession = villager.getVillagerData().profession().unwrapKey()
                    .map(key -> key.identifier().toString()).orElse("");
            } catch (Throwable ignored) {
            }
        }
        var uuid = entity.getUUID();
        subject.seed = uuid.getMostSignificantBits() * 0x9E3779B97F4A7C15L + uuid.getLeastSignificantBits();
        return subject;
    }

    private static ModelPart bakeVariants(String name, VariantPlan plan, LayerDefinition layer) {
        final List<Binding> bindings = new ArrayList<>();
        final MeshDefinition[] captured = new MeshDefinition[1];
        layer.apply(mesh -> {
            MeshDefinition copy = mesh.transformed(pose -> pose);
            for (int index = 0; index < plan.modelCount; index++) {
                VBVCemJem jem = index < plan.jems.size() ? plan.jems.get(index) : null;
                Binding binding = jem == null ? null : new Binding(name, jem, "EMF_v" + (index + 1) + "_");
                if (binding != null) {
                    binding.install(copy.getRoot());
                }
                bindings.add(binding);
            }
            captured[0] = copy;
            return copy;
        });
        ModelPart root = LayerDefinition.create(captured[0], plan.texW, plan.texH).bakeRoot();
        VariantSet set = new VariantSet(name, plan);
        for (int index = 0; index < bindings.size(); index++) {
            Binding binding = bindings.get(index);
            if (binding != null) {
                binding.patchFaces(root);
                set.variants.add(binding.finishVariant(root, index + 1));
            }
        }
        if (set.variants.isEmpty()) {
            return root;
        }
        variantModels.put(root, set);
        set.apply(set.variants.get(0));
        int animated = 0;
        for (Variant variant : set.variants) if (variant.rig != null) animated++;
        System.out.println(LOG + name + ": " + set.variants.size() + " variants baked (" + animated + " with animation lines)");
        return root;
    }

    private static final class VariantPlan {
        final List<VBVCemJem> jems;
        final int modelCount;
        final VBVCemVariants.Set rules;
        final int texW;
        final int texH;

        VariantPlan(List<VBVCemJem> jems, int modelCount, VBVCemVariants.Set rules, int texW, int texH) {
            this.jems = jems;
            this.modelCount = modelCount;
            this.rules = rules;
            this.texW = texW;
            this.texH = texH;
        }
    }

    /** One baked alternative and the parts it shows while it is the selected variant. */
    private static final class Variant {
        final int modelIndex;
        final List<ModelPart> customRoots;
        final List<ModelPart> replaced;
        final List<ModelPart> hidden;
        final VBVCemRig rig;
        int rule;

        Variant(int modelIndex, List<ModelPart> customRoots, List<ModelPart> replaced,
                List<ModelPart> hidden, VBVCemRig rig) {
            this.modelIndex = modelIndex;
            this.customRoots = customRoots;
            this.replaced = replaced;
            this.hidden = hidden;
            this.rig = rig;
        }
    }

    /** The variants of one baked entity model, and which one the entity currently shows. */
    private static final class VariantSet {
        final String entity;
        final VariantPlan plan;
        final List<Variant> variants = new ArrayList<>();

        VariantSet(String entity, VariantPlan plan) {
            this.entity = entity;
            this.plan = plan;
        }

        Variant select(Object state) {
            VBVCemVariants.Subject subject = subject(state);
            int modelIndex = 1;
            int rule = 0;
            if (plan.rules != null) {
                rule = plan.rules.ruleIndex(subject);
                modelIndex = plan.rules.modelIndex(subject, plan.modelCount);
            } else if (plan.modelCount > 1 && subject.seed != 0L) {
                modelIndex = 1 + Math.floorMod((int) (subject.seed ^ (subject.seed >>> 32)), plan.modelCount);
            }
            Variant chosen = null;
            for (Variant variant : variants) {
                if (variant.modelIndex == modelIndex) {
                    chosen = variant;
                    break;
                }
            }
            if (chosen == null) chosen = variants.get(0);
            chosen.rule = rule;
            return chosen;
        }

        void apply(Variant chosen) {
            if (chosen == null) return;
            for (Variant variant : variants) {
                for (ModelPart part : variant.customRoots) part.visible = false;
                for (ModelPart part : variant.hidden) part.visible = true;
                for (ModelPart part : variant.replaced) part.skipDraw = false;
            }
            for (ModelPart part : chosen.customRoots) part.visible = true;
            for (ModelPart part : chosen.hidden) part.visible = false;
            for (ModelPart part : chosen.replaced) part.skipDraw = true;
        }
    }

    /**
     * Random entity textures for one vanilla texture. The texture hook asks this for the entity's
     * variant; without that hook the base texture (and the single-texture redirect) is used.
     */
    private static final class TextureVariants {
        final String entity;
        final List<VBVCemJem> jems;
        final VBVCemVariants.Set rules;
        final Identifier[] textures;

        TextureVariants(String entity, List<VBVCemJem> jems, VBVCemVariants.Set rules) {
            this.entity = entity;
            this.jems = jems;
            this.rules = rules;
            int count = jems.size();
            if (rules != null) {
                for (VBVCemVariants.Rule rule : rules.rules) {
                    for (int index : rule.textures) count = Math.max(count, index);
                }
            }
            count = Math.max(1, Math.min(MAX_VARIANTS, count));
            textures = new Identifier[count];
            for (int index = 0; index < count; index++) {
                Identifier resolved = null;
                if (index < jems.size() && jems.get(index) != null) {
                    resolved = resolveTexture(entity + (index == 0 ? "" : String.valueOf(index + 1)), jems.get(index));
                }
                if (resolved == null && index > 0) {
                    resolved = randomTexture(vanillaTexturePath(entity), index + 1);
                }
                textures[index] = resolved;
            }
        }

        /** OptiFine puts alternates under optifine/random/ or next to the vanilla texture. */
        private static Identifier randomTexture(String vanilla, int number) {
            if (vanilla == null || !vanilla.endsWith(".png")) return null;
            String base = vanilla.substring(0, vanilla.length() - 4);
            String relative = base.startsWith("textures/") ? base.substring("textures/".length()) : base;
            String file = relative.substring(relative.lastIndexOf('/') + 1);
            String[] candidates = {
                "optifine/random/" + relative + number + ".png",
                "optifine/mob/" + relative + number + ".png",
                "optifine/cem/" + file + number + ".png",
                "emf/cem/" + file + number + ".png",
                base + number + ".png"
            };
            for (String path : candidates) {
                Identifier candidate = Identifier.withDefaultNamespace(path);
                if (manager.getResource(candidate).isPresent()) return candidate;
            }
            return null;
        }

        /** A texture-only random entity set (no CEM model). */
        TextureVariants(String entity, VBVCemVariants.Set rules, String vanilla) {
            this.entity = entity;
            this.jems = List.of();
            this.rules = rules;
            int count = 1;
            if (rules != null) {
                for (VBVCemVariants.Rule rule : rules.rules) {
                    for (int index : rule.textures) count = Math.max(count, index);
                }
            }
            count = Math.max(1, Math.min(MAX_VARIANTS, count));
            textures = new Identifier[count];
            for (int index = 1; index < count; index++) {
                textures[index] = randomTexture(vanilla, index + 1);
            }
        }

        Identifier textureFor(Object state) {
            VBVCemVariants.Subject subject = subject(state);
            int model = 1;
            if (jems.size() > 1) {
                model = 1 + Math.floorMod((int) (subject.seed ^ (subject.seed >>> 32)), jems.size());
            }
            int index;
            if (rules == null) {
                index = model;
            } else {
                model = rules.modelIndex(subject, jems.size());
                index = rules.textureIndex(subject, textures.length);
                // A CEM model may name its own texture. When a matching rule only picks models,
                // follow the model's texture instead of forcing every variant back to texture 1.
                int rule = rules.ruleIndex(subject);
                boolean ruleHasTextures = false;
                for (VBVCemVariants.Rule candidate : rules.rules) {
                    if (candidate.index == rule && candidate.textures.length > 0) ruleHasTextures = true;
                }
                if (!ruleHasTextures) index = model;
            }
            if (index < 1 || index > textures.length) return null;
            return textures[index - 1];
        }
    }

    private static void report(String key, String message) {
        if (reported.add(key)) {
            System.out.println(LOG + message);
        }
    }

    // ---------------------------------------------------------------------------------------
    // Binding a parsed model onto a vanilla layer
    // ---------------------------------------------------------------------------------------

    private static ModelPart bakeWith(String name, VBVCemJem jem, LayerDefinition layer, boolean followMain) {
        final Binding binding = new Binding(name, jem);
        final MeshDefinition[] captured = new MeshDefinition[1];
        layer.apply(mesh -> {
            MeshDefinition copy = mesh.transformed(pose -> pose);
            binding.install(copy.getRoot());
            captured[0] = copy;
            return copy;
        });
        ModelPart root = LayerDefinition.create(captured[0], jem.texW, jem.texH).bakeRoot();
        binding.patchFaces(root);
        binding.registerRig(root, followMain);
        return root;
    }

    /** Everything that is known while one model is being put together. */
    private static final class Binding {
        final String entity;
        final VBVCemJem jem;
        /** Joined path of the parts a custom box list sits in -> boxes with their own UVs ("path#index"). */
        final Map<String, VBVCemJem.Box> patches = new HashMap<>();
        /** Custom part id -> names from the root down to it. */
        final Map<String, List<String>> customPaths = new HashMap<>();
        /** OptiFine part name -> names from the root down to the vanilla part it replaces. */
        final Map<String, List<String>> vanillaPaths = new HashMap<>();
        /** Copy-on-write copies of the vanilla definitions on the paths that were changed. */
        final Map<String, PartDefinition> copies = new HashMap<>();
        int skippedParts;
        /** Empty for a normal single model; {@code EMF_v2_} and the like for a random variant. */
        final String prefix;
        /** Variant paths whose vanilla boxes are hidden while this variant is selected. */
        final List<List<String>> replacedPaths = new ArrayList<>();
        /** Variant paths hidden while this variant is selected (vanilla children it does not use). */
        final List<List<String>> hiddenPaths = new ArrayList<>();

        Binding(String entity, VBVCemJem jem) {
            this(entity, jem, "");
        }

        Binding(String entity, VBVCemJem jem, String prefix) {
            this.entity = entity;
            this.jem = jem;
            this.prefix = prefix == null ? "" : prefix;
        }

        void install(PartDefinition root) {
            if (!prefix.isEmpty()) {
                installAdditive(root);
                return;
            }
            // 1. Which vanilla part does each top-level JEM part belong to? (before anything is changed)
            Set<String> specified = new HashSet<>();
            Map<VBVCemJem.Part, List<String>> targets = new java.util.LinkedHashMap<>();
            for (VBVCemJem.Part part : jem.parts) {
                List<String> path = locate(root, part.part);
                if (path == null) {
                    skippedParts++;
                    report("part-" + entity + "-" + part.part, entity + ".jem: no part named '" + part.part + "' in the vanilla model, skipped");
                    continue;
                }
                targets.put(part, path);
                vanillaPaths.putIfAbsent(part.part, path);
                specified.add(path.isEmpty() ? "root" : path.get(path.size() - 1));
            }

            // 2. Change the vanilla definitions (on copies) and add the custom parts.
            Set<String> cleaned = new HashSet<>();
            for (Map.Entry<VBVCemJem.Part, List<String>> entry : targets.entrySet()) {
                VBVCemJem.Part part = entry.getKey();
                List<String> path = entry.getValue();
                String key = String.join("/", path);
                PartDefinition target = copyOf(root, path);
                // A "root" entry only adds parts (and animations) to the model root: the vanilla parts it does
                // not list stay as they are, so a jem that only carries animation lines (armor, capes) works.
                if (!part.attach && !path.isEmpty() && cleaned.add(key)) {
                    {
                        // Drop the vanilla boxes of this part, keep its pose and children.
                        PartDefinition parent = copyOf(root, path.subList(0, path.size() - 1));
                        target = parent.addOrReplaceChild(path.get(path.size() - 1), CubeListBuilder.create(), poseOf(target));
                        copies.put(key, target);
                    }
                    // Vanilla child parts the pack does not mention disappear with it.
                    List<String> hide = new ArrayList<>();
                    for (Map.Entry<String, PartDefinition> child : target.getChildren()) {
                        if (!specified.contains(child.getKey()) && !child.getKey().startsWith("EMF_")) {
                            hide.add(child.getKey());
                        }
                    }
                    for (String childName : hide) {
                        target.clearChild(childName).clearRecursively();
                    }
                }
                addCustom(target, path, part);
            }
        }

        /** Adds this variant's parts under the vanilla parts without touching the vanilla boxes. */
        private void installAdditive(PartDefinition root) {
            Set<String> specified = new HashSet<>();
            Map<VBVCemJem.Part, List<String>> targets = new java.util.LinkedHashMap<>();
            for (VBVCemJem.Part part : jem.parts) {
                List<String> path = locate(root, part.part);
                if (path == null) {
                    skippedParts++;
                    report("part-" + entity + "-" + part.part, entity + ".jem: no part named '" + part.part + "' in the vanilla model, skipped");
                    continue;
                }
                targets.put(part, path);
                vanillaPaths.putIfAbsent(part.part, path);
                specified.add(path.isEmpty() ? "root" : path.get(path.size() - 1));
            }
            for (Map.Entry<VBVCemJem.Part, List<String>> entry : targets.entrySet()) {
                VBVCemJem.Part part = entry.getKey();
                List<String> path = entry.getValue();
                PartDefinition target = copyOf(root, path);
                if (!part.attach && !path.isEmpty()) {
                    replacedPaths.add(path);
                    for (Map.Entry<String, PartDefinition> child : target.getChildren()) {
                        if (!specified.contains(child.getKey()) && !child.getKey().startsWith("EMF_")) {
                            List<String> hidden = new ArrayList<>(path);
                            hidden.add(child.getKey());
                            hiddenPaths.add(hidden);
                        }
                    }
                }
                addCustom(target, path, part);
            }
        }

        private void addCustom(PartDefinition parent, List<String> parentPath, VBVCemJem.Part part) {
            String id = prefix + part.id;
            List<String> path = new ArrayList<>(parentPath);
            path.add(id);
            PartPose pose = new PartPose(part.x, part.y, part.z, part.xRot, part.yRot, part.zRot, part.scale, part.scale, part.scale);
            PartDefinition definition = parent.addOrReplaceChild(id, boxes(part, path), pose);
            customPaths.putIfAbsent(id, path);
            for (VBVCemJem.Part child : part.children) {
                addCustom(definition, path, child);
            }
        }

        private CubeListBuilder boxes(VBVCemJem.Part part, List<String> path) {
            CubeListBuilder builder = CubeListBuilder.create();
            String key = "/" + String.join("/", path);
            int index = 0;
            for (VBVCemJem.Box box : part.boxes) {
                builder.texOffs(box.u, box.v).mirror(box.standard && part.mirrorU)
                    .addBox(box.x, box.y, box.z, box.w, box.h, box.d, new CubeDeformation(box.growX, box.growY, box.growZ));
                if (!box.standard) {
                    patches.put(key + "#" + index, box);
                }
                index++;
            }
            return builder;
        }

        /** The copy of the vanilla definition at a path, made once; the shared originals are never changed. */
        private PartDefinition copyOf(PartDefinition root, List<String> path) {
            if (path.isEmpty()) {
                return root;
            }
            String key = String.join("/", path);
            PartDefinition known = copies.get(key);
            if (known != null) {
                return known;
            }
            PartDefinition parent = copyOf(root, path.subList(0, path.size() - 1));
            String name = path.get(path.size() - 1);
            PartDefinition copy = parent.getChild(name).transformed(pose -> pose);
            parent.addOrReplaceChild(name, copy);
            copies.put(key, copy);
            return copy;
        }

        /** Finds the vanilla part an OptiFine part name stands for; null when it does not exist. */
        private List<String> locate(PartDefinition root, String optifineName) {
            if ("root".equals(optifineName)) {
                return new ArrayList<>();
            }
            String mapped = VBVCemNames.vanilla(entity, optifineName);
            List<String> path = find(root, mapped);
            if (path == null && !mapped.equals(optifineName)) {
                path = find(root, optifineName);
            }
            if (path == null) {
                for (String alias : aliases(optifineName)) {
                    path = find(root, alias);
                    if (path != null) {
                        break;
                    }
                }
            }
            return path;
        }

        /** Applies the custom face UVs (and hides the faces without one) on the baked cubes. */
        void patchFaces(ModelPart root) {
            if (patches.isEmpty()) {
                return;
            }
            final int w = jem.texW;
            final int h = jem.texH;
            root.visit(new PoseStack(), (pose, partPath, cubeIndex, cube) -> {
                VBVCemJem.Box box = patches.get(partPath + "#" + cubeIndex);
                if (box != null) {
                    patchCube(cube, box, w, h);
                }
            });
        }

        /** Builds the part list, the hidden/replaced sets and the animation rig of one variant. */
        Variant finishVariant(ModelPart root, int modelIndex) {
            List<ModelPart> customRoots = new ArrayList<>();
            for (VBVCemJem.Part part : jem.parts) {
                List<String> path = customPaths.get(prefix + part.id);
                ModelPart custom = path == null ? null : walk(root, path);
                if (custom != null) customRoots.add(custom);
            }
            List<ModelPart> replaced = new ArrayList<>();
            for (List<String> path : replacedPaths) {
                ModelPart part = walk(root, path);
                if (part != null) replaced.add(part);
            }
            List<ModelPart> hidden = new ArrayList<>();
            for (List<String> path : hiddenPaths) {
                ModelPart part = walk(root, path);
                if (part != null) hidden.add(part);
            }
            Map<String, ModelPart> named = new HashMap<>();
            named.put("root", root);
            for (Map.Entry<String, List<String>> entry : vanillaPaths.entrySet()) {
                ModelPart part = walk(root, entry.getValue());
                if (part != null) named.putIfAbsent(entry.getKey(), part);
            }
            for (Map.Entry<String, List<String>> entry : customPaths.entrySet()) {
                ModelPart part = walk(root, entry.getValue());
                if (part == null) continue;
                named.putIfAbsent(entry.getKey(), part);
                if (!prefix.isEmpty() && entry.getKey().startsWith(prefix)) {
                    named.putIfAbsent(entry.getKey().substring(prefix.length()), part);
                }
            }
            trackParts(vanillaPaths.values());
            List<String[]> lines = new ArrayList<>();
            for (VBVCemJem.Part part : jem.parts) {
                lines.addAll(part.animations);
            }
            VBVCemRig rig = null;
            if (!lines.isEmpty()) {
                rig = new VBVCemRig(entity, storeFor(entity), named, root.createPartLookup(), lines);
            }
            return new Variant(modelIndex, customRoots, replaced, hidden, rig);
        }

        void registerRig(ModelPart root, boolean followMain) {
            Map<String, ModelPart> named = new HashMap<>();
            named.put("root", root);
            for (Map.Entry<String, List<String>> entry : vanillaPaths.entrySet()) {
                ModelPart part = walk(root, entry.getValue());
                if (part != null) {
                    named.putIfAbsent(entry.getKey(), part);
                }
            }
            for (Map.Entry<String, List<String>> entry : customPaths.entrySet()) {
                ModelPart part = walk(root, entry.getValue());
                if (part != null) {
                    named.putIfAbsent(entry.getKey(), part);
                }
            }
            trackParts(vanillaPaths.values());
            List<String[]> lines = new ArrayList<>();
            for (VBVCemJem.Part part : jem.parts) {
                lines.addAll(part.animations);
            }
            VBVCemRig rig = null;
            if (!lines.isEmpty()) {
                rig = new VBVCemRig(entity, storeFor(entity), named, root.createPartLookup(), lines);
                rig.layer = followMain;
                rig.armor = entity.endsWith("_inner_armor") || entity.endsWith("_outer_armor")
                    || "helmet".equals(entity) || "chestplate".equals(entity) || "leggings".equals(entity)
                    || "boots".equals(entity) || "inner_armor".equals(entity) || "outer_armor".equals(entity);
                rigs.put(root, rig);
            } else if (followMain) {
                followers.put(root, BODY_PARTS);
            }
            System.out.println(LOG + entity + ".jem: " + customPaths.size() + " custom parts, "
                + (jem.parts.size() - skippedParts) + "/" + jem.parts.size() + " vanilla parts replaced, "
                + (rig == null ? 0 : rig.lineCount()) + " animation lines"
                + (rig != null && rig.skippedCount() > 0 ? " (" + rig.skippedCount() + " skipped)" : ""));
        }
    }

    private static ModelPart walk(ModelPart root, List<String> path) {
        ModelPart current = root;
        for (String name : path) {
            if (!current.hasChild(name)) {
                return null;
            }
            current = current.getChild(name);
        }
        return current;
    }

    /** Breadth-first search for a part by name; returns the names from the root down to it. */
    private static List<String> find(PartDefinition root, String name) {
        ArrayDeque<PartDefinition> queue = new ArrayDeque<>();
        ArrayDeque<List<String>> paths = new ArrayDeque<>();
        queue.add(root);
        paths.add(new ArrayList<>());
        while (!queue.isEmpty()) {
            PartDefinition current = queue.poll();
            List<String> currentPath = paths.poll();
            for (Map.Entry<String, PartDefinition> child : current.getChildren()) {
                List<String> childPath = new ArrayList<>(currentPath);
                childPath.add(child.getKey());
                if (child.getKey().equals(name)) {
                    return childPath;
                }
                queue.add(child.getValue());
                paths.add(childPath);
            }
        }
        return null;
    }

    private static PartPose poseOf(PartDefinition definition) {
        final PartPose[] out = new PartPose[1];
        definition.transformed(pose -> {
            out[0] = pose;
            return pose;
        });
        return out[0];
    }

    /** Older names that some resource packs and OptiFine tables use, tried when the usual lookup fails. */
    private static String[] aliases(String name) {
        switch (name) {
            case "headwear": return new String[]{"hat"};
            case "right": return new String[]{"right_body_stick"};
            case "left": return new String[]{"left_body_stick"};
            case "waist": return new String[]{"shoulder_stick"};
            case "base": return new String[]{"base_plate"};
            case "leg1": return new String[]{"right_hind_leg"};
            case "leg2": return new String[]{"left_hind_leg"};
            case "leg3": return new String[]{"right_front_leg"};
            case "leg4": return new String[]{"left_front_leg"};
            default: return new String[0];
        }
    }

    // ---------------------------------------------------------------------------------------
    // Custom UV boxes
    // ---------------------------------------------------------------------------------------

    /**
     * Corner indices of the polygon drawn for each JEM face key (down, up, north, south, west, east).
     * The JEM keys are given for flipped y/x axes, which is how every exporter writes them, so "up" is
     * the box's lower-y face and "west" its higher-x face, as in Entity Model Features.
     */
    private static final int[][] FACE_CORNERS = {
        {7, 6, 2, 3}, // uvDown
        {0, 1, 5, 4}, // uvUp
        {1, 0, 3, 2}, // uvNorth
        {4, 5, 6, 7}, // uvSouth
        {5, 1, 2, 6}, // uvWest
        {0, 4, 7, 3}  // uvEast
    };
    private static final Direction[] FACE_FACING = {
        Direction.UP, Direction.DOWN, Direction.NORTH, Direction.SOUTH, Direction.EAST, Direction.WEST
    };

    /**
     * Replaces the six polygons of a baked cube: faces with a UV rectangle are drawn from it, every
     * other face collapses to nothing (all four vertices on one corner). The game's cube renderer
     * takes positions from the vertices' corner indices, so those are kept.
     */
    private static void patchCube(ModelPart.Cube cube, VBVCemJem.Box box, int texW, int texH) {
        if (cube.polygons.length != 6) {
            return;
        }
        ModelPart.Vertex[] corner = new ModelPart.Vertex[8];
        for (ModelPart.Polygon polygon : cube.polygons) {
            for (ModelPart.Vertex vertex : polygon.vertices()) {
                corner[vertex.corner()] = vertex;
            }
        }
        for (ModelPart.Vertex vertex : corner) {
            if (vertex == null) {
                return;
            }
        }
        for (int face = 0; face < 6; face++) {
            float[] rect = box.uv[face];
            ModelPart.Vertex[] vertices = new ModelPart.Vertex[4];
            if (rect == null) {
                for (int i = 0; i < 4; i++) {
                    vertices[i] = corner[0];
                }
                cube.polygons[face] = new ModelPart.Polygon(vertices, 0.0F, 0.0F, 0.0F, 0.0F, texW, texH, false, Direction.DOWN);
            } else {
                for (int i = 0; i < 4; i++) {
                    vertices[i] = corner[FACE_CORNERS[face][i]];
                }
                cube.polygons[face] = new ModelPart.Polygon(vertices, rect[0], rect[1], rect[2], rect[3], texW, texH, false, FACE_FACING[face]);
            }
        }
    }
}

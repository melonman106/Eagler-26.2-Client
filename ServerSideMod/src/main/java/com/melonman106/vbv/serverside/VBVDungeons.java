package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.protocol.DungeonBalance;
import com.melonman106.vbv.serverside.protocol.DungeonDifficulty;
import com.melonman106.vbv.serverside.protocol.DungeonLayout;
import com.melonman106.vbv.serverside.protocol.DungeonLedger;
import com.melonman106.vbv.serverside.protocol.DungeonTitles;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.particles.SimpleParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerBossEvent;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.BossEvent;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.warden.Warden;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.storage.LevelData;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Difficulty-based dungeon runs in the custom {@code vbv_required_mods:dungeon} dimension. Each run is one connected
 * dungeon of rooms and hallways in a private lane: Coal Caverns, the End Citadel, the Hard Dungeon or Boss Rush.
 * Before a player enters, every mob left in their lane is killed. In a normal run the player kills every ordinary
 * mob, then the final boss; Boss Rush is 14 consecutive bosses. Clearing opens a gold exit pad and returns the player
 * to the overworld spawn. There is no shop floor in the dungeon; the token shop opens from anywhere via
 * {@code /dungeon shop} once the player has cleared a dungeon.
 */
public final class VBVDungeons implements DedicatedServerModInitializer {
    public static final ResourceKey<Level> DUNGEON_LEVEL = ResourceKey.create(
        Registries.DIMENSION, Identifier.fromNamespaceAndPath(VBVRequiredMods.MOD_ID, "dungeon"));
    private static final Logger LOGGER = LoggerFactory.getLogger("VBVDungeon");
    private static final Map<UUID, ActiveRun> ACTIVE = new HashMap<>();
    private static boolean luckPermsTitles;

    @Override
    public void onInitializeServer() {
        luckPermsTitles = FabricLoader.getInstance().isModLoaded("luckperms");
        if (luckPermsTitles) LOGGER.info("LuckPerms found: dungeon titles are enabled.");
        else LOGGER.info("LuckPerms not found: dungeon titles are off.");

        ServerLifecycleEvents.SERVER_STARTED.register(server -> {
            if (server.getLevel(DUNGEON_LEVEL) == null) {
                LOGGER.error("Dungeon dimension {} did not load. Check the dimension data files in the mod jar.", DUNGEON_LEVEL.identifier());
            } else {
                LOGGER.info("Dungeon dimension {} is ready. Use /dungeon to pick a difficulty.", DUNGEON_LEVEL.identifier());
            }
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            cleanupAll(server);
            DungeonInventory.clearAll();
            DungeonProtection.clear();
            DungeonShopMenu.clear();
            DungeonDifficultyMenu.clear();
        });

        CommandRegistrationCallback.EVENT.register((dispatcher, registry, selection) -> {
            dispatcher.register(Commands.literal("dungeon")
                .executes(VBVDungeons::menuCommand)
                .then(Commands.literal("leave").executes(VBVDungeons::leaveCommand))
                .then(Commands.literal("status").executes(VBVDungeons::statusCommand))
                .then(Commands.literal("titles").executes(VBVDungeons::titlesCommand))
                .then(Commands.literal("shop").executes(VBVDungeons::shopCommand))
                .then(Commands.literal("start")
                    .then(Commands.argument("difficulty", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            for (DungeonDifficulty mode : DungeonDifficulty.all()) builder.suggest(mode.id());
                            return builder.buildFuture();
                        })
                        .executes(VBVDungeons::startCommand))));
            dispatcher.register(Commands.literal("dungeons")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("start")
                    .then(Commands.argument("difficulty", StringArgumentType.word())
                        .suggests((context, builder) -> {
                            for (DungeonDifficulty mode : DungeonDifficulty.all()) builder.suggest(mode.id());
                            return builder.buildFuture();
                        })
                        .executes(VBVDungeons::startCommand))));
            dispatcher.register(Commands.literal("tokens").executes(VBVDungeons::tokensCommand));
        });

        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayer player) DungeonInventory.capture(player);
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register(VBVDungeons::onDeath);
        ServerPlayerEvents.AFTER_RESPAWN.register(DungeonInventory::restore);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> syncTitle(handler.getPlayer()));
        ServerTickEvents.END_SERVER_TICK.register(VBVDungeons::tick);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID id = handler.getPlayer().getUUID();
            leaveRun(id, server);
        });
        DungeonProtection.register();
    }

    /** Sets the player's LuckPerms prefix to the chosen title, or the highest title unlocked by their clears. */
    static void syncTitle(ServerPlayer player) {
        if (!luckPermsTitles) return;
        try {
            DungeonState state = state(player.level().getServer());
            DungeonLedger ledger = state.ledger();
            UUID id = player.getUUID();
            DungeonTitles.TitleSpec title = DungeonTitles.resolve(ledger.clearedMask(id), ledger.titleChoice(id));
            LuckPermsTitles.update(id, title);
        } catch (Throwable error) {
            LOGGER.warn("Could not apply the dungeon title for {}: {}", player.getScoreboardName(), error.toString());
        }
    }

    /** Saves a title choice for the player and updates their prefix. Returns false when the title is still locked. */
    static boolean chooseTitle(ServerPlayer player, String choice) {
        DungeonState state = state(player.level().getServer());
        if (!state.ledger().setTitleChoice(player.getUUID(), choice)) return false;
        state.setDirty();
        syncTitle(player);
        return true;
    }

    static boolean titlesActive() {
        return luckPermsTitles;
    }

    static DungeonState state(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(DungeonState.TYPE);
    }

    // ---- commands ----

    private static int menuCommand(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        if (player.level().dimension().equals(DUNGEON_LEVEL)) {
            chat(player, "You are in a dungeon. Use /dungeon leave before starting another.", ChatFormatting.YELLOW);
            return 0;
        }
        openDifficultyMenu(player);
        return 1;
    }

    private static int startCommand(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        String raw = StringArgumentType.getString(context, "difficulty");
        DungeonDifficulty mode = DungeonDifficulty.byId(raw);
        if (mode == null) {
            player.sendSystemMessage(Component.literal("Unknown difficulty '" + raw + "'. Use coal, end, hard or rush.").withStyle(ChatFormatting.RED));
            return 0;
        }
        return startRequested(player, mode) ? 1 : 0;
    }

    static void openDifficultyMenu(ServerPlayer player) {
        player.openMenu(new SimpleMenuProvider((containerId, inventory, p) -> new DungeonDifficultyMenu(containerId, inventory),
            Component.literal("Dungeon Difficulties").withStyle(ChatFormatting.DARK_PURPLE)));
    }

    /** Starts a difficulty for a player outside the dungeon. Used by the difficulty menu and commands. */
    static boolean startRequested(ServerPlayer player, DungeonDifficulty mode) {
        MinecraftServer server = player.level().getServer();
        ServerLevel dungeon = server.getLevel(DUNGEON_LEVEL);
        if (dungeon == null) {
            chat(player, "The dungeon dimension is not loaded on this server.", ChatFormatting.RED);
            return false;
        }
        if (player.level().dimension().equals(DUNGEON_LEVEL)) {
            chat(player, "You are already in a dungeon. Use /dungeon leave first.", ChatFormatting.YELLOW);
            return false;
        }
        DungeonState state = state(server);
        if (!enterDungeon(player, dungeon, state, mode, true)) {
            chat(player, "Could not enter " + mode.displayName() + ". Check the server log.", ChatFormatting.RED);
            return false;
        }
        return true;
    }

    private static int leaveCommand(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        MinecraftServer server = context.getSource().getServer();
        if (!player.level().dimension().equals(DUNGEON_LEVEL)) {
            chat(player, "You are not in a dungeon.", ChatFormatting.YELLOW);
            return 0;
        }
        leaveRun(player.getUUID(), server);
        if (!teleportToOverworld(player, server)) {
            chat(player, "Could not find the overworld spawn point.", ChatFormatting.RED);
            return 0;
        }
        chat(player, "You left the dungeon. Keep inventory is off again. Use /dungeon to start a new run.", ChatFormatting.GRAY);
        return 1;
    }

    private static int statusCommand(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        DungeonLedger ledger = state(context.getSource().getServer()).ledger();
        UUID id = player.getUUID();
        chat(player, "Dungeon difficulty: " + ledger.selectedDifficulty(id).displayName()
            + " (" + ledger.selectedDifficulty(id).difficultyLabel() + ")", ChatFormatting.GRAY);
        List<String> cleared = new ArrayList<>();
        for (DungeonDifficulty mode : DungeonDifficulty.all()) {
            if (ledger.hasCleared(id, mode)) cleared.add(mode.displayName());
        }
        chat(player, "Cleared: " + (cleared.isEmpty() ? "none yet" : String.join(", ", cleared))
            + " (" + ledger.clears(id) + " total clears)", ChatFormatting.GREEN);
        ActiveRun active = ACTIVE.get(id);
        if (active != null) {
            if (active.cleared) {
                chat(player, "Run complete! Step on the gold exit pad in the boss room or use /dungeon leave.", ChatFormatting.GREEN);
            } else if (active.mode == DungeonDifficulty.BOSS_RUSH) {
                chat(player, "Boss Rush wave " + Math.min(active.waveIndex + 1, DungeonBalance.rushWaveCount())
                    + "/" + DungeonBalance.rushWaveCount(), ChatFormatting.RED);
            } else if (active.bossSpawned) {
                chat(player, "Boss room open: defeat " + DungeonBalance.boss(active.mode).name() + ".", ChatFormatting.RED);
            } else {
                chat(player, "Enemies left: " + active.mobs.size() + " (then defeat the boss).", ChatFormatting.RED);
            }
        }
        chat(player, "Tokens: " + ledger.tokens(id), ChatFormatting.GOLD);
        chat(player, ledger.shopUnlocked(id)
            ? "Shop: unlocked at spawn - use /dungeon shop anywhere (stock improves with clears, 10+ clears sell God Apples)."
            : "Shop: locked - clear any dungeon to unlock it, then use /dungeon shop anywhere.", ChatFormatting.GOLD);
        chat(player, "Titles: use /dungeon titles to choose one.", ChatFormatting.LIGHT_PURPLE);
        return 1;
    }

    private static int titlesCommand(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        player.openMenu(new SimpleMenuProvider((containerId, inventory, p) -> new DungeonTitleMenu(containerId, inventory),
            Component.literal("Dungeon Titles").withStyle(ChatFormatting.DARK_PURPLE)));
        return 1;
    }

    private static int shopCommand(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        MinecraftServer server = context.getSource().getServer();
        DungeonLedger ledger = state(server).ledger();
        if (!ledger.shopUnlocked(player.getUUID())) {
            chat(player, "The shop is locked. Clear any dungeon difficulty to unlock it.", ChatFormatting.YELLOW);
            return 0;
        }
        player.openMenu(new SimpleMenuProvider((containerId, inventory, p) -> new DungeonShopMenu(containerId, inventory),
            Component.literal("Dungeon Shop").withStyle(ChatFormatting.GOLD)));
        return 1;
    }

    private static int tokensCommand(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        ServerPlayer player = context.getSource().getPlayerOrException();
        long tokens = state(context.getSource().getServer()).ledger().tokens(player.getUUID());
        chat(player, "You have " + tokens + " tokens.", ChatFormatting.GOLD);
        return 1;
    }

    // ---- entering, leaving and clearing runs ----

    private static boolean enterDungeon(ServerPlayer player, ServerLevel dungeon, DungeonState state,
                                        DungeonDifficulty mode, boolean announce) {
        UUID owner = player.getUUID();
        DungeonLedger ledger = state.ledger();
        ledger.setSelectedDifficulty(owner, mode);
        state.setDirty();
        cleanup(owner, dungeon.getServer());

        int lane = ledger.lane(owner);
        int originX = DungeonLayout.originX(lane);
        DungeonLayout.Plan plan = DungeonLayout.plan(mode);

        // Requirement: kill every mob in this lane before the player enters, so nothing from an earlier run is left.
        DungeonArena.clearLaneBeforeEntry(dungeon, originX);

        boolean rebuilt;
        try {
            rebuilt = DungeonArena.ensureDungeon(dungeon, originX, mode);
        } catch (RuntimeException ex) {
            LOGGER.error("Could not build {} at lane x={}.", mode.id(), originX, ex);
            return false;
        }
        if (rebuilt) {
            int cleared = ledger.clearPlacedBlocksIn(owner,
                originX - DungeonLayout.LANE_HALF_WIDTH, DungeonLayout.FLOOR_Y - 2, DungeonLayout.LANE_MIN_Z,
                originX + DungeonLayout.LANE_HALF_WIDTH, DungeonLayout.CEILING_Y + 2, DungeonLayout.LANE_MAX_Z);
            if (cleared > 0) state.setDirty();
        }
        DungeonArena.clearDroppedItems(dungeon, originX);

        ActiveRun active = new ActiveRun(owner, mode, originX, plan);
        ACTIVE.put(owner, active);
        boolean moved = player.teleportTo(dungeon, originX + plan.entryX() + 0.5, DungeonLayout.entryY(),
            plan.entryZ() + 0.5, Set.of(), 0.0f, 0.0f, true);
        if (!moved) {
            LOGGER.warn("Could not teleport {} into {}.", player.getScoreboardName(), mode.id());
            cleanup(owner, dungeon.getServer());
            return false;
        }
        player.resetFallDistance();
        player.setDeltaMovement(Vec3.ZERO);

        if (mode == DungeonDifficulty.BOSS_RUSH) {
            active.waveIndex = 0;
            spawnRushBoss(active, player, dungeon, 0);
        } else {
            spawnRegularMobs(dungeon, active, player);
            if (active.mobs.isEmpty()) spawnFinalBoss(active, player, dungeon);
        }
        if (announce) announceStart(player, active);
        return true;
    }

    private static void announceStart(ServerPlayer player, ActiveRun active) {
        player.sendSystemMessage(Component.literal(active.mode.displayName() + " - " + active.mode.difficultyLabel())
            .withStyle(ChatFormatting.GOLD));
        player.sendSystemMessage(Component.literal(active.mode.description()).withStyle(ChatFormatting.YELLOW));
        if (active.mode == DungeonDifficulty.BOSS_RUSH) {
            player.sendSystemMessage(Component.literal("Boss Rush: defeat all " + DungeonBalance.rushWaveCount()
                + " bosses in a row. Enter the Abyss arena down the hallway.").withStyle(ChatFormatting.RED));
        } else {
            player.sendSystemMessage(Component.literal("Kill all " + active.mobs.size()
                + " enemies in the rooms and hallways, then defeat the boss in the final room.").withStyle(ChatFormatting.YELLOW));
        }
        player.sendSystemMessage(Component.literal("Dungeon blocks are protected: you can place your own blocks and break only those. Use /dungeon leave to return to spawn.")
            .withStyle(ChatFormatting.GRAY));
    }

    private static boolean teleportToOverworld(ServerPlayer player, MinecraftServer server) {
        ServerLevel overworld = server.overworld();
        LevelData.RespawnData spawn = server.getRespawnData();
        Vec3 target = Vec3.atBottomCenterOf(spawn.pos());
        boolean moved = player.teleportTo(overworld, target.x(), target.y(), target.z(), Set.of(), 0.0f, 0.0f, true);
        if (moved) {
            player.resetFallDistance();
            player.setDeltaMovement(Vec3.ZERO);
        }
        return moved;
    }

    private static void completeRun(ActiveRun active, ServerPlayer owner, ServerLevel dungeon, DungeonState state) {
        if (active.cleared) return;
        active.cleared = true;
        removeBossBar(active);
        DungeonLedger ledger = state.ledger();
        boolean firstClear = ledger.markModeCleared(active.owner, active.mode);
        long reward = active.mode.tokenReward();
        ledger.addTokens(active.owner, reward);
        state.setDirty();
        DungeonArena.setExitPad(dungeon, active.originX, active.plan, true);
        DungeonTitles.TitleSpec unlocked = DungeonTitles.titleFor(ledger.clearedMask(active.owner));
        chat(owner, active.mode.displayName() + " complete! You earned " + reward + " tokens.", ChatFormatting.GREEN);
        if (firstClear) {
            chat(owner, "First clear of " + active.mode.displayName() + "! Your automatic title is now "
                + unlocked.name() + ". Use /dungeon titles to choose a title.", ChatFormatting.GOLD);
        }
        chat(owner, "Step on the gold exit pad in the boss room to return to spawn, or use /dungeon leave.", ChatFormatting.GRAY);
        action(owner, active.mode.displayName() + " complete!", ChatFormatting.GREEN);
        syncTitle(owner);
    }

    private static void removeBossBar(ActiveRun active) {
        if (active.bossBar == null) return;
        active.bossBar.removeAllPlayers();
        active.bossBar.setVisible(false);
        active.bossBar = null;
    }

    // ---- mobs ----

    private static void spawnRegularMobs(ServerLevel dungeon, ActiveRun active, ServerPlayer owner) {
        int count = DungeonBalance.mobCount(active.mode);
        if (count <= 0) return;
        java.util.Random random = new java.util.Random(owner.getUUID().getLeastSignificantBits()
            ^ ((long) active.mode.ordinal() * 0x9E3779B97F4A7C15L) ^ ((long) dungeon.getServer().getTickCount() * 31L));
        List<DungeonLayout.Room> rooms = active.plan.combatRooms();
        for (int i = 0; i < count; i++) {
            DungeonLayout.Room room = rooms.get(i % rooms.size());
            String id = DungeonBalance.pickMob(active.mode, room.theme(), random.nextInt());
            if (id.isEmpty()) continue;
            int spawnX = room.centerX();
            int spawnZ = room.centerZ();
            boolean found = false;
            int rangeX = Math.max(2, room.halfX() - 2);
            int rangeZ = Math.max(2, room.halfZ() - 2);
            for (int attempt = 0; attempt < 48; attempt++) {
                int dx = room.centerX() + random.nextInt(rangeX * 2 + 1) - rangeX;
                int dz = room.centerZ() + random.nextInt(rangeZ * 2 + 1) - rangeZ;
                if (Math.abs(dx - active.plan.entryX()) <= 2 && Math.abs(dz - active.plan.entryZ()) <= 2) continue;
                BlockPos feet = new BlockPos(active.originX + dx, DungeonLayout.FEET_Y, dz);
                if (DungeonArena.openSpawnSpace(dungeon, feet, active.plan, active.originX)) {
                    spawnX = dx;
                    spawnZ = dz;
                    found = true;
                    break;
                }
            }
            if (!found) continue;
            Mob mob = createMob(dungeon, id, active.originX + spawnX, DungeonLayout.FEET_Y, spawnZ);
            if (mob == null) continue;
            mob.setPersistenceRequired();
            mob.setCanPickUpLoot(false);
            double health = multiplyBase(mob, Attributes.MAX_HEALTH, DungeonBalance.mobHealthMultiplier(active.mode), 1.0);
            mob.setHealth((float) health);
            multiplyBase(mob, Attributes.ATTACK_DAMAGE, DungeonBalance.mobDamageMultiplier(active.mode), 0.0);
            mob.setTarget(owner);
            active.mobs.put(mob.getUUID(), mob);
        }
    }

    private static void spawnFinalBoss(ActiveRun active, ServerPlayer owner, ServerLevel dungeon) {
        if (active.bossSpawned || active.cleared || active.mode == DungeonDifficulty.BOSS_RUSH) return;
        DungeonBalance.BossSpec spec = DungeonBalance.boss(active.mode);
        if (!spawnBoss(active, owner, dungeon, spec, false, 0)) {
            active.nextBossAttemptTick = dungeon.getServer().getTickCount() + 40L;
            LOGGER.warn("Could not spawn the {} boss {}. Retrying in 2 seconds.", active.mode.id(), spec.entityId());
            return;
        }
        active.bossSpawned = true;
        chat(owner, "All enemies are dead! " + spec.name() + " has appeared in the boss room.", ChatFormatting.RED);
        action(owner, spec.name() + " has appeared!", ChatFormatting.RED);
    }

    private static void spawnRushBoss(ActiveRun active, ServerPlayer owner, ServerLevel dungeon, int wave) {
        List<DungeonBalance.BossSpec> waves = DungeonBalance.rushBosses();
        if (wave < 0 || wave >= waves.size() || active.cleared) return;
        DungeonBalance.BossSpec spec = waves.get(wave);
        if (!spawnBoss(active, owner, dungeon, spec, true, wave)) {
            active.nextBossAttemptTick = dungeon.getServer().getTickCount() + 40L;
            LOGGER.warn("Could not spawn Boss Rush wave {} boss {}. Retrying in 2 seconds.", wave + 1, spec.entityId());
            return;
        }
        String label = "Boss Rush wave " + (wave + 1) + "/" + waves.size() + ": " + spec.name()
            + (spec.variant() ? " (variant)" : "");
        chat(owner, label + ".", spec.variant() ? ChatFormatting.DARK_PURPLE : ChatFormatting.RED);
        action(owner, label, ChatFormatting.RED);
    }

    private static boolean spawnBoss(ActiveRun active, ServerPlayer owner, ServerLevel dungeon,
                                     DungeonBalance.BossSpec spec, boolean rush, int wave) {
        int x = active.plan.bossSpawnX();
        int z = active.plan.bossSpawnZ();
        Mob mob = createMob(dungeon, spec.entityId(), active.originX + x, DungeonLayout.FEET_Y, z);
        if (mob == null) return false;
        mob.setPersistenceRequired();
        mob.setCanPickUpLoot(false);
        String label = spec.name() + (spec.variant() ? " [VARIANT]" : "")
            + (rush ? " - Wave " + (wave + 1) + "/" + DungeonBalance.rushWaveCount() : " - " + active.mode.displayName());
        mob.setCustomName(Component.literal(label).withStyle(bossChatColor(spec.theme()), ChatFormatting.BOLD));
        mob.setCustomNameVisible(true);

        AttributeInstance maxHealth = mob.getAttribute(Attributes.MAX_HEALTH);
        double health = DungeonBalance.bossHealth(active.mode, spec);
        if (maxHealth != null) maxHealth.setBaseValue(health);
        mob.setHealth((float) health);
        AttributeInstance damage = mob.getAttribute(Attributes.ATTACK_DAMAGE);
        if (damage != null) damage.setBaseValue(DungeonBalance.bossDamage(active.mode, spec));
        AttributeInstance knockback = mob.getAttribute(Attributes.KNOCKBACK_RESISTANCE);
        if (knockback != null) knockback.setBaseValue(DungeonBalance.bossKnockbackResistance(spec));
        AttributeInstance scale = mob.getAttribute(Attributes.SCALE);
        if (scale != null) {
            scale.setBaseValue(spec.scale());
            mob.refreshDimensions();
        }
        equipBoss(mob, spec);
        addBossEffects(mob, active.mode, spec);
        mob.setTarget(owner);
        active.boss = mob;
        active.bossId = mob.getUUID();
        ServerBossEvent bar = new ServerBossEvent(UUID.randomUUID(),
            Component.literal(label).withStyle(bossChatColor(spec.theme()), ChatFormatting.BOLD),
            bossBarColor(spec.theme()), BossEvent.BossBarOverlay.NOTCHED_10);
        bar.setProgress(1.0f);
        bar.setDarkenScreen(false);
        bar.addPlayer(owner);
        active.bossBar = bar;
        dungeon.playSound(null, active.originX + x + 0.5, DungeonLayout.FEET_Y, z + 0.5,
            SoundEvents.ENDER_DRAGON_GROWL, SoundSource.HOSTILE, 1.0f, spec.variant() ? 0.55f : 0.75f);
        return true;
    }

    private static void equipBoss(Mob mob, DungeonBalance.BossSpec spec) {
        Item weapon = switch (spec.theme()) {
            case AZALEA_LAKE -> Items.TRIDENT;
            case DEEPSLATE_MINE, ABYSS -> Items.NETHERITE_AXE;
            case AMETHYST_GEODE -> Items.DIAMOND_SWORD;
            case DRIPSTONE_GROTTO, END_CITY -> Items.BOW;
            case MOSSY_RUINS -> Items.GOLDEN_SWORD;
            case RUINED_STOREHOUSE -> Items.IRON_AXE;
            default -> null;
        };
        if (weapon != null) {
            mob.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(weapon));
            mob.setDropChance(EquipmentSlot.MAINHAND, 0.0f);
        }
        if (spec.theme() == DungeonBalance.Theme.DEEPSLATE_MINE) {
            mob.setItemSlot(EquipmentSlot.HEAD, new ItemStack(Items.GOLDEN_HELMET));
            mob.setDropChance(EquipmentSlot.HEAD, 0.0f);
        }
        if (spec.variant()) {
            mob.setItemSlot(EquipmentSlot.CHEST, new ItemStack(Items.NETHERITE_CHESTPLATE));
            mob.setDropChance(EquipmentSlot.CHEST, 0.0f);
        }
    }

    private static void addBossEffects(Mob mob, DungeonDifficulty mode, DungeonBalance.BossSpec spec) {
        effect(mob, MobEffects.FIRE_RESISTANCE, 0);
        effect(mob, MobEffects.GLOWING, 0);
        switch (spec.theme()) {
            case COAL_MINE -> {
                effect(mob, MobEffects.SPEED, 0);
                effect(mob, MobEffects.REGENERATION, 0);
            }
            case AZALEA_LAKE -> {
                effect(mob, MobEffects.SPEED, 0);
                effect(mob, MobEffects.STRENGTH, 0);
            }
            case MOSSY_RUINS, DRIPSTONE_GROTTO, RUINED_STOREHOUSE -> {
                effect(mob, MobEffects.SPEED, 0);
                effect(mob, MobEffects.RESISTANCE, 0);
            }
            case MUSHROOM_HOLLOW -> {
                effect(mob, MobEffects.SPEED, 0);
                effect(mob, MobEffects.RESISTANCE, 1);
            }
            case DEEPSLATE_MINE -> {
                effect(mob, MobEffects.SPEED, 0);
                effect(mob, MobEffects.STRENGTH, 1);
            }
            case AMETHYST_GEODE, END_CITY -> {
                effect(mob, MobEffects.SPEED, 1);
                effect(mob, MobEffects.STRENGTH, 0);
            }
            case BASALT_CAVERN -> {
                effect(mob, MobEffects.SPEED, 0);
                effect(mob, MobEffects.STRENGTH, 0);
            }
            case BOSS_ARENA, ABYSS -> {
                effect(mob, MobEffects.SPEED, 0);
                effect(mob, MobEffects.STRENGTH, 0);
                effect(mob, MobEffects.RESISTANCE, 0);
            }
        }
        if (mode.hard()) {
            effect(mob, MobEffects.SPEED, 1);
            effect(mob, MobEffects.STRENGTH, 1);
            effect(mob, MobEffects.RESISTANCE, 1);
            effect(mob, MobEffects.REGENERATION, 0);
        }
        if (spec.variant()) {
            effect(mob, MobEffects.STRENGTH, 2);
            effect(mob, MobEffects.RESISTANCE, 2);
            effect(mob, MobEffects.SPEED, 1);
        }
    }

    private static void effect(LivingEntity entity, Holder<MobEffect> effect, int amplifier) {
        entity.addEffect(new MobEffectInstance(effect, MobEffectInstance.INFINITE_DURATION, amplifier, false, false));
    }

    private static ChatFormatting bossChatColor(DungeonBalance.Theme theme) {
        return switch (theme) {
            case COAL_MINE -> ChatFormatting.GRAY;
            case AZALEA_LAKE -> ChatFormatting.AQUA;
            case MOSSY_RUINS -> ChatFormatting.GREEN;
            case DRIPSTONE_GROTTO -> ChatFormatting.GOLD;
            case MUSHROOM_HOLLOW -> ChatFormatting.LIGHT_PURPLE;
            case DEEPSLATE_MINE -> ChatFormatting.DARK_GRAY;
            case AMETHYST_GEODE -> ChatFormatting.LIGHT_PURPLE;
            case BASALT_CAVERN -> ChatFormatting.GOLD;
            case RUINED_STOREHOUSE -> ChatFormatting.YELLOW;
            case BOSS_ARENA, ABYSS -> ChatFormatting.DARK_PURPLE;
            case END_CITY -> ChatFormatting.LIGHT_PURPLE;
        };
    }

    private static BossEvent.BossBarColor bossBarColor(DungeonBalance.Theme theme) {
        return switch (theme) {
            case COAL_MINE -> BossEvent.BossBarColor.WHITE;
            case AZALEA_LAKE -> BossEvent.BossBarColor.BLUE;
            case MOSSY_RUINS -> BossEvent.BossBarColor.GREEN;
            case DRIPSTONE_GROTTO, BASALT_CAVERN, RUINED_STOREHOUSE -> BossEvent.BossBarColor.YELLOW;
            case MUSHROOM_HOLLOW, AMETHYST_GEODE, END_CITY -> BossEvent.BossBarColor.PINK;
            case DEEPSLATE_MINE -> BossEvent.BossBarColor.WHITE;
            case BOSS_ARENA, ABYSS -> BossEvent.BossBarColor.PURPLE;
        };
    }

    private static SimpleParticleType bossParticle(DungeonBalance.Theme theme) {
        return switch (theme) {
            case COAL_MINE -> ParticleTypes.SMOKE;
            case AZALEA_LAKE -> ParticleTypes.SPLASH;
            case MOSSY_RUINS -> ParticleTypes.HAPPY_VILLAGER;
            case DRIPSTONE_GROTTO -> ParticleTypes.ASH;
            case MUSHROOM_HOLLOW -> ParticleTypes.CRIMSON_SPORE;
            case DEEPSLATE_MINE, BOSS_ARENA, ABYSS -> ParticleTypes.SCULK_SOUL;
            case AMETHYST_GEODE -> ParticleTypes.ENCHANT;
            case BASALT_CAVERN -> ParticleTypes.FLAME;
            case RUINED_STOREHOUSE -> ParticleTypes.CLOUD;
            case END_CITY -> ParticleTypes.PORTAL;
        };
    }

    private static Mob createMob(ServerLevel dungeon, String entityId, int x, int y, int z) {
        Identifier id = Identifier.tryParse(entityId);
        if (id == null) {
            LOGGER.warn("Invalid dungeon mob id {}.", entityId);
            return null;
        }
        EntityType<?> type = BuiltInRegistries.ENTITY_TYPE.getValue(id);
        if (type == null) {
            LOGGER.warn("Unknown dungeon mob type {}.", entityId);
            return null;
        }
        Entity spawned = type.spawn(dungeon, new BlockPos(x, y, z), EntitySpawnReason.COMMAND);
        if (spawned instanceof Mob mob) return mob;
        if (spawned != null) spawned.discard();
        LOGGER.warn("Dungeon mob {} is not a mob.", entityId);
        return null;
    }

    private static double multiplyBase(Mob mob, Holder<net.minecraft.world.entity.ai.attributes.Attribute> attribute,
                                       double multiplier, double floorValue) {
        AttributeInstance instance = mob.getAttribute(attribute);
        if (instance == null) return floorValue;
        double value = instance.getBaseValue() * multiplier;
        if (attribute == Attributes.MAX_HEALTH) value = Math.max(1.0, Math.ceil(value));
        else value = Math.max(floorValue, value);
        instance.setBaseValue(value);
        return value;
    }

    // ---- events and ticking ----

    private static void onDeath(LivingEntity entity, DamageSource source) {
        if (!(entity.level() instanceof ServerLevel dungeon) || !dungeon.dimension().equals(DUNGEON_LEVEL)) return;
        if (entity instanceof ServerPlayer deadPlayer) {
            // A dungeon death ends the run; the player respawns at the normal overworld spawn.
            UUID id = deadPlayer.getUUID();
            ActiveRun active = ACTIVE.get(id);
            if (active != null) DungeonArena.clearDroppedItems(dungeon, active.originX);
            cleanup(id, dungeon.getServer());
            return;
        }
        ActiveRun active = null;
        boolean wasBoss = false;
        for (ActiveRun candidate : ACTIVE.values()) {
            if (candidate.mobs.remove(entity.getUUID()) != null) {
                active = candidate;
                break;
            }
            if (entity.getUUID().equals(candidate.bossId)) {
                active = candidate;
                wasBoss = true;
                break;
            }
        }
        if (active == null) return;
        MinecraftServer server = dungeon.getServer();
        ServerPlayer owner = server.getPlayerList().getPlayer(active.owner);
        if (wasBoss) {
            handleBossDefeated(active, owner, dungeon, state(server));
            return;
        }
        if (owner != null && active.mobs.isEmpty() && !active.bossSpawned && !active.cleared
            && active.mode != DungeonDifficulty.BOSS_RUSH) {
            spawnFinalBoss(active, owner, dungeon);
        }
    }

    private static void handleBossDefeated(ActiveRun active, ServerPlayer owner, ServerLevel dungeon, DungeonState state) {
        active.boss = null;
        active.bossId = null;
        removeBossBar(active);
        if (active.cleared || owner == null) return;
        if (active.mode == DungeonDifficulty.BOSS_RUSH) {
            int next = active.waveIndex + 1;
            if (next >= DungeonBalance.rushWaveCount()) {
                completeRun(active, owner, dungeon, state);
            } else {
                active.waveIndex = next;
                active.nextWaveTick = dungeon.getServer().getTickCount() + 60L;
                chat(owner, "Boss defeated! Next wave in 3 seconds...", ChatFormatting.GOLD);
                action(owner, "Next wave in 3 seconds...", ChatFormatting.GOLD);
            }
        } else if (active.mobs.isEmpty()) {
            completeRun(active, owner, dungeon, state);
        }
    }

    private static void tick(MinecraftServer server) {
        DungeonInventory.tick(server);
        DungeonShopMenu.tick(server);
        DungeonDifficultyMenu.tick(server);
        ServerLevel dungeon = server.getLevel(DUNGEON_LEVEL);
        if (dungeon == null) return;
        DungeonState state = state(server);

        // Players left in the dungeon dimension without an active run (after a restart or a teleport) go to spawn.
        for (ServerPlayer player : new ArrayList<>(server.getPlayerList().getPlayers())) {
            if (!player.isAlive() || !player.level().dimension().equals(DUNGEON_LEVEL)) continue;
            if (!ACTIVE.containsKey(player.getUUID())) {
                teleportToOverworld(player, server);
                chat(player, "No active dungeon run. You were returned to spawn. Use /dungeon to start one.", ChatFormatting.YELLOW);
            }
        }

        for (ActiveRun active : new ArrayList<>(ACTIVE.values())) {
            ServerPlayer owner = server.getPlayerList().getPlayer(active.owner);
            if (owner == null || !owner.isAlive() || !owner.level().dimension().equals(DUNGEON_LEVEL)) {
                DungeonArena.clearDroppedItems(dungeon, active.originX);
                cleanup(active.owner, server);
                continue;
            }
            // Backup for mobs that vanished without firing the death event.
            active.mobs.values().removeIf(mob -> mob == null || !mob.isAlive() || mob.isRemoved());
            if (active.bossId != null && (active.boss == null || !active.boss.isAlive() || active.boss.isRemoved())) {
                handleBossDefeated(active, owner, dungeon, state);
            }
            boolean readyForBoss = server.getTickCount() >= active.nextBossAttemptTick;
            if (active.mode == DungeonDifficulty.BOSS_RUSH) {
                if (!active.cleared && active.bossId == null && active.waveIndex < DungeonBalance.rushWaveCount()
                    && server.getTickCount() >= active.nextWaveTick && readyForBoss) {
                    spawnRushBoss(active, owner, dungeon, active.waveIndex);
                }
            } else if (!active.cleared && !active.bossSpawned && active.mobs.isEmpty() && readyForBoss) {
                spawnFinalBoss(active, owner, dungeon);
            }

            for (Mob mob : active.mobs.values()) keepInDungeon(mob, dungeon, active, false);
            if (active.boss != null) {
                keepInDungeon(active.boss, dungeon, active, true);
                if (active.boss instanceof Warden warden && warden.getAngerManagement().getActiveAnger(owner) < 60) {
                    warden.increaseAngerAt(owner, 80, false);
                }
                if (active.boss.getTarget() == null && server.getTickCount() % 20 == 0) active.boss.setTarget(owner);
                tickBossAura(dungeon, active, server.getTickCount());
            }
            if (active.boss != null && active.bossBar != null) {
                active.bossBar.addPlayer(owner);
                float progress = Math.max(0.0f, Math.min(1.0f, active.boss.getHealth() / active.boss.getMaxHealth()));
                active.bossBar.setProgress(progress);
            }

            // Catch a player who falls out of the dungeon.
            if (owner.getY() < DungeonLayout.FLOOR_Y - 8) {
                owner.teleportTo(dungeon, active.originX + active.plan.entryX() + 0.5, DungeonLayout.entryY(),
                    active.plan.entryZ() + 0.5, Set.of(), 0.0f, 0.0f, true);
                owner.resetFallDistance();
                owner.setDeltaMovement(Vec3.ZERO);
            }

            BlockPos feet = owner.blockPosition();
            if (DungeonLayout.isExitPadAt(feet.getX(), feet.getY(), feet.getZ(), active.originX, active.plan)) {
                if (active.cleared) {
                    DungeonArena.clearDroppedItems(dungeon, active.originX);
                    cleanup(active.owner, server);
                    if (teleportToOverworld(owner, server)) {
                        chat(owner, "You left the dungeon. Keep inventory is off again. Use /dungeon to start a new run.", ChatFormatting.GRAY);
                    }
                    continue;
                } else if (server.getTickCount() >= active.nextPadWarning) {
                    action(owner, active.mode == DungeonDifficulty.BOSS_RUSH
                        ? "Defeat every boss to open the exit."
                        : "Kill all enemies and defeat the boss to open the exit.", ChatFormatting.YELLOW);
                    active.nextPadWarning = server.getTickCount() + 40L;
                }
            }
        }
    }

    /** Keeps an ordinary mob anywhere inside the connected floor plan, and a boss inside the boss room. */
    private static void keepInDungeon(Mob mob, ServerLevel dungeon, ActiveRun active, boolean boss) {
        double x = mob.getX();
        double y = mob.getY();
        double z = mob.getZ();
        int dx = (int) Math.floor(x - active.originX);
        int dz = (int) Math.floor(z);
        boolean inside = active.plan.isInside(dx, dz) && y >= DungeonLayout.FLOOR_Y && y <= DungeonLayout.ROOM_TOP_Y + 1.2;
        if (boss) {
            DungeonLayout.Room room = active.plan.bossRoom();
            inside = inside && room.contains(dx, dz) && y <= DungeonLayout.ROOM_TOP_Y + 1.5;
        }
        if (inside) return;
        double tx;
        double tz;
        if (boss) {
            tx = active.plan.bossSpawnX() + 0.5;
            tz = active.plan.bossSpawnZ() + 0.5;
        } else {
            List<DungeonLayout.Room> rooms = active.plan.combatRooms();
            int n = mob.getId();
            DungeonLayout.Room room = rooms.get(Math.floorMod(n, rooms.size()));
            tx = room.centerX() + 0.5 + (Math.floorMod(n * 7, 5) - 2);
            tz = room.centerZ() + 0.5 + (Math.floorMod(n * 13, 5) - 2);
        }
        mob.teleportTo(dungeon, active.originX + tx, DungeonLayout.FEET_Y, tz, Set.of(), mob.getYRot(), mob.getXRot(), true);
        mob.resetFallDistance();
        mob.setDeltaMovement(Vec3.ZERO);
    }

    private static void tickBossAura(ServerLevel dungeon, ActiveRun active, long tick) {
        if (active.boss == null || tick % 6L != 0L) return;
        ServerLevel level = active.boss.level() instanceof ServerLevel serverLevel ? serverLevel : dungeon;
        DungeonBalance.Theme theme = active.mode == DungeonDifficulty.BOSS_RUSH
            ? DungeonBalance.rushBosses().get(Math.min(active.waveIndex, DungeonBalance.rushWaveCount() - 1)).theme()
            : DungeonBalance.boss(active.mode).theme();
        SimpleParticleType particle = bossParticle(theme);
        level.sendParticles(particle, active.boss.getX(), active.boss.getY() + active.boss.getBbHeight() * 0.6,
            active.boss.getZ(), 10, 0.7, 0.8, 0.7, 0.01);
    }

    private static void cleanup(UUID owner, MinecraftServer server) {
        ActiveRun active = ACTIVE.remove(owner);
        if (active == null) return;
        removeBossBar(active);
        for (Mob mob : active.mobs.values()) {
            if (mob != null && mob.isAlive() && !mob.isRemoved()) mob.discard();
        }
        if (active.boss != null && active.boss.isAlive() && !active.boss.isRemoved()) active.boss.discard();
        ServerLevel dungeon = server.getLevel(DUNGEON_LEVEL);
        if (dungeon != null) DungeonArena.clearLaneMobs(dungeon, active.originX);
        active.mobs.clear();
        active.boss = null;
        active.bossId = null;
    }

    private static void cleanupAll(MinecraftServer server) {
        for (UUID owner : new ArrayList<>(ACTIVE.keySet())) cleanup(owner, server);
    }

    /** Leaves one active run: removes dropped items in its lane, then discards its mobs and boss bar. */
    private static void leaveRun(UUID owner, MinecraftServer server) {
        ActiveRun active = ACTIVE.get(owner);
        if (active != null) {
            ServerLevel dungeon = server.getLevel(DUNGEON_LEVEL);
            if (dungeon != null) DungeonArena.clearDroppedItems(dungeon, active.originX);
        }
        cleanup(owner, server);
    }

    private static void chat(ServerPlayer player, String text, ChatFormatting color) {
        player.sendSystemMessage(Component.literal(text).withStyle(color));
    }

    private static void action(ServerPlayer player, String text, ChatFormatting color) {
        player.sendOverlayMessage(Component.literal(text).withStyle(color));
    }

    /** One active run in memory. Mobs and the boss bar are discarded when the player leaves or dies. */
    private static final class ActiveRun {
        final UUID owner;
        final DungeonDifficulty mode;
        final int originX;
        final DungeonLayout.Plan plan;
        final Map<UUID, Mob> mobs = new LinkedHashMap<>();
        Mob boss;
        UUID bossId;
        ServerBossEvent bossBar;
        boolean bossSpawned;
        boolean cleared;
        int waveIndex = -1;
        long nextWaveTick;
        long nextBossAttemptTick;
        long nextPadWarning;

        ActiveRun(UUID owner, DungeonDifficulty mode, int originX, DungeonLayout.Plan plan) {
            this.owner = owner;
            this.mode = mode;
            this.originX = originX;
            this.plan = plan;
        }
    }
}

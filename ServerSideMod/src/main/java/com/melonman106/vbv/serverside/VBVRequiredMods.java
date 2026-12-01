package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.net.ModsListPayload;
import com.melonman106.vbv.serverside.net.RequiredModsPayload;
import com.melonman106.vbv.serverside.protocol.Config;
import com.melonman106.vbv.serverside.protocol.ModsCheck;
import com.melonman106.vbv.serverside.protocol.ModsList;
import com.melonman106.vbv.serverside.protocol.RequiredModsMessage;
import com.melonman106.vbv.serverside.protocol.Requirement;
import com.mojang.brigadier.context.CommandContext;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.permissions.Permissions;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server half of the VBV "this server needs client mods" protocol.
 *
 * <p>When a player joins, this mod waits for the {@code vbvclient:mods} list the VBV client sends at play login (for a
 * few seconds, in case a client sends nothing at all). It compares that list with the mods in
 * {@code config/vbv-required-mods.json} by exact id and version range and, when something is missing, sends the
 * {@code vbvclient:required_mods} message that opens the client's download screen. With {@code "enforce": true} a
 * player who still does not have the mods after {@code kickDelaySeconds} is disconnected with a reason that names
 * them.</p>
 *
 * <p>Everything runs on the server thread: the payload handler and the delayed checks both hop over with
 * {@code executeIfPossible}, so the per-player map needs no locking.</p>
 */
public final class VBVRequiredMods implements DedicatedServerModInitializer {
    public static final String MOD_ID = "vbv_required_mods";
    private static final Logger LOGGER = LoggerFactory.getLogger("VBVRequiredMods");

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "vbv-required-mods");
        thread.setDaemon(true);
        return thread;
    });
    private static Config config = Config.parse(Config.defaults());

    @Override
    public void onInitializeServer() {
        reloadConfig();

        PayloadTypeRegistry.serverboundPlay().register(ModsListPayload.TYPE, ModsListPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RequiredModsPayload.TYPE, RequiredModsPayload.CODEC);

        ServerPlayNetworking.registerGlobalReceiver(ModsListPayload.TYPE, (payload, context) ->
            context.server().executeIfPossible(() -> received(context.player(), payload.json())));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> joined(handler.getPlayer()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> left(handler.getPlayer()));

        CommandRegistrationCallback.EVENT.register((dispatcher, buildContext, selection) -> dispatcher.register(
            Commands.literal("vbvmods")
                .requires(source -> source.permissions().hasPermission(Permissions.COMMANDS_ADMIN))
                .then(Commands.literal("reload").executes(VBVRequiredMods::reloadCommand))
                .then(Commands.literal("status").executes(VBVRequiredMods::statusCommand))));
    }

    // ---- config ----

    private static Config reloadConfig() {
        Path path = FabricLoader.getInstance().getConfigDir().resolve(Config.FILE_NAME);
        Config loaded;
        try {
            if (!Files.isRegularFile(path)) {
                Files.createDirectories(path.getParent());
                Files.writeString(path, Config.defaults(), StandardCharsets.UTF_8);
                LOGGER.info("Wrote a default config to {}.", path);
            }
            loaded = Config.parse(Files.readString(path, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException ex) {
            LOGGER.error("Could not read {}; no mods will be required.", path, ex);
            loaded = Config.parse(Config.defaults());
        }
        config = loaded;
        for (String problem : loaded.problems) LOGGER.warn("{}: {}", path, problem);
        if (loaded.mods.isEmpty()) {
            LOGGER.info("No client mods are required. Add them to {} and run /vbvmods reload.", path);
        } else {
            LOGGER.info("Requiring {} client mod(s){}: {}.", loaded.mods.size(),
                loaded.enforce ? ", enforcing" : "", describe(loaded.mods));
        }
        return loaded;
    }

    // ---- join and the client's list ----

    private static void joined(ServerPlayer player) {
        Session session = SESSIONS.computeIfAbsent(player.getUUID(), uuid -> new Session());
        if (session.list != null || config.mods.isEmpty()) {
            evaluate(player, session);
            return;
        }
        session.cancelCheck();
        MinecraftServer server = player.level().getServer();
        if (server == null) return;
        UUID uuid = player.getUUID();
        session.check = TIMER.schedule(() -> server.executeIfPossible(() -> {
            ServerPlayer online = server.getPlayerList().getPlayer(uuid);
            if (online != null) evaluate(online, session);
        }), config.modsListTimeoutSeconds, TimeUnit.SECONDS);
    }

    private static void received(ServerPlayer player, String json) {
        Session session = SESSIONS.get(player.getUUID());
        if (session == null) return;
        ModsList.Result list = ModsList.parse(json);
        if (!list.ok()) {
            LOGGER.warn("Ignoring the mods list from {}: {}", name(player), String.join(" ", list.problems()));
            return;
        }
        session.list = list;
        session.cancelCheck();
        evaluate(player, session);
    }

    private static void left(ServerPlayer player) {
        Session session = SESSIONS.remove(player.getUUID());
        if (session != null) {
            session.cancelCheck();
            session.cancelKick();
        }
    }

    // ---- checking and telling the player ----

    private static void evaluate(ServerPlayer player, Session session) {
        Config current = config;
        if (current.mods.isEmpty() || canBypass(player)) {
            session.cancelKick();
            return;
        }

        List<ModsCheck.Missing> missing = ModsCheck.check(current.mods, session.list);
        if (missing.isEmpty()) {
            session.cancelKick();
            LOGGER.info("{} has every required client mod.", name(player));
            return;
        }

        sendRequirement(player, current);
        LOGGER.info("{} is missing client mods: {}", name(player), ModsCheck.summary(missing));
        if (current.enforce) scheduleKick(player, session, current);
    }

    private static void sendRequirement(ServerPlayer player, Config current) {
        try {
            ServerPlayNetworking.send(player,
                new RequiredModsPayload(RequiredModsMessage.build(current.message, current.mods)));
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not send the required mods message to {}.", name(player), ex);
        }
    }

    private static void scheduleKick(ServerPlayer player, Session session, Config current) {
        session.cancelKick();
        MinecraftServer server = player.level().getServer();
        if (server == null) return;
        UUID uuid = player.getUUID();
        session.kick = TIMER.schedule(() -> server.executeIfPossible(() -> {
            ServerPlayer online = server.getPlayerList().getPlayer(uuid);
            Session now = SESSIONS.get(uuid);
            if (online == null || now == null) return;
            List<ModsCheck.Missing> missing = ModsCheck.check(config.mods, now.list);
            if (missing.isEmpty()) {
                now.cancelKick();
                return;
            }
            online.connection.disconnect(Component.literal(kickMessage(missing)));
            LOGGER.info("Kicked {}: missing client mods: {}", name(online), ModsCheck.summary(missing));
        }), Math.max(0, current.kickDelaySeconds), TimeUnit.SECONDS);
    }

    /** An admin may join without the mods, which matters while setting the server up. */
    private static boolean canBypass(ServerPlayer player) {
        return player.permissions().hasPermission(Permissions.COMMANDS_ADMIN);
    }

    private static String kickMessage(List<ModsCheck.Missing> missing) {
        List<String> parts = new ArrayList<>();
        for (ModsCheck.Missing entry : missing) parts.add(entry.requirement().name());
        return "This server needs client mods: " + String.join(", ", parts)
            + ". Install them from the client's Imported Mods screen (allow this server under Servers), then join again.";
    }

    private static String name(ServerPlayer player) {
        return player.getName().getString();
    }

    private static String describe(List<Requirement> mods) {
        List<String> parts = new ArrayList<>();
        for (Requirement requirement : mods) parts.add(requirement.id() + " " + requirement.version());
        return String.join(", ", parts);
    }

    // ---- /vbvmods ----

    private static int reloadCommand(CommandContext<CommandSourceStack> context) {
        Config loaded = reloadConfig();
        CommandSourceStack source = context.getSource();
        source.sendSuccess(() -> Component.literal("VBV required mods: " + loaded.mods.size() + " mod(s), "
            + (loaded.enforce ? "enforcing" : "not enforcing") + "."), true);
        for (String problem : loaded.problems) source.sendFailure(Component.literal(problem));

        MinecraftServer server = source.getServer();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Session session = SESSIONS.computeIfAbsent(player.getUUID(), uuid -> new Session());
            evaluate(player, session);
        }
        return loaded.problems.isEmpty() ? 1 : 0;
    }

    private static int statusCommand(CommandContext<CommandSourceStack> context) {
        Config current = config;
        CommandSourceStack source = context.getSource();
        source.sendSuccess(() -> Component.literal("Required client mods: "
            + (current.mods.isEmpty() ? "none" : describe(current.mods))
            + (current.enforce ? " (enforcing)" : " (not enforcing)")), false);

        MinecraftServer server = source.getServer();
        if (server.getPlayerList().getPlayers().isEmpty()) {
            source.sendSuccess(() -> Component.literal("No players online."), false);
            return 1;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Session session = SESSIONS.get(player.getUUID());
            String state;
            if (current.mods.isEmpty()) {
                state = "ok (nothing required)";
            } else if (session == null || session.list == null) {
                state = "no mods list received";
            } else {
                List<ModsCheck.Missing> missing = ModsCheck.check(current.mods, session.list);
                state = missing.isEmpty() ? "ok" : "missing " + ModsCheck.summary(missing);
            }
            source.sendSuccess(() -> Component.literal(name(player) + ": " + state), false);
        }
        return 1;
    }

    /** What the mod remembers about one player between the join and the checks. */
    private static final class Session {
        private ModsList.Result list;
        private ScheduledFuture<?> check;
        private ScheduledFuture<?> kick;

        void cancelCheck() {
            if (check != null) {
                check.cancel(false);
                check = null;
            }
        }

        void cancelKick() {
            if (kick != null) {
                kick.cancel(false);
                kick = null;
            }
        }
    }
}

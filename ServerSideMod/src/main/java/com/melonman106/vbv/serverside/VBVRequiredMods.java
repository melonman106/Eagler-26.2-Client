package com.melonman106.vbv.serverside;

import com.melonman106.vbv.serverside.net.ModDataPayload;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import net.fabricmc.api.DedicatedServerModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.registry.RegistryAttribute;
import net.fabricmc.fabric.api.event.registry.RegistryAttributeHolder;
import net.fabricmc.fabric.api.networking.v1.FabricServerConfigurationPacketListenerImpl;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;
import net.minecraft.server.permissions.Permissions;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server half of the VBV "this server needs client mods" protocol.
 *
 * <p>The client sends its {@code vbvclient:mods} list while it is still configuring the connection, before it joins
 * the world. This mod reads that copy and, with {@code "enforce": true}, holds the configuration open until the list
 * arrives and disconnects a player whose list does not satisfy {@code config/vbv-required-mods.json} right there -
 * the player never reaches the world. Without enforcement the player joins and the {@code vbvclient:required_mods}
 * message opens the client's download screen; the play-phase copy of the list is read too, for a client that only
 * sends that one.</p>
 *
 * <p>Everything that touches the player map runs on the server thread: the payload handlers hop over with
 * {@code executeIfPossible}, and the configuration timeout runs through the same queue.</p>
 */
public final class VBVRequiredMods implements DedicatedServerModInitializer {
    public static final String MOD_ID = "vbv_required_mods";
    private static final Logger LOGGER = LoggerFactory.getLogger("VBVRequiredMods");

    private static final Map<UUID, Session> SESSIONS = new HashMap<>();
    /** The list a client sent while configuring, kept until it joins or the connection ends. */
    private static final Map<UUID, ConfigSession> CONFIG_SESSIONS = new ConcurrentHashMap<>();
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(runnable -> {
        Thread thread = new Thread(runnable, "vbv-required-mods");
        thread.setDaemon(true);
        return thread;
    });
    private static volatile Config config = Config.parse(Config.defaults());

    @Override
    public void onInitializeServer() {
        reloadConfig();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> allowClientsWithoutRegistrySync());

        PayloadTypeRegistry.serverboundConfiguration().register(ModsListPayload.TYPE, ModsListPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ModsListPayload.TYPE, ModsListPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(RequiredModsPayload.TYPE, RequiredModsPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ModDataPayload.TYPE, ModDataPayload.CODEC);

        ServerConfigurationNetworking.registerGlobalReceiver(ModsListPayload.TYPE, (payload, context) ->
            context.server().executeIfPossible(() -> configurationList(context.packetListener(), payload.json())));
        ServerConfigurationConnectionEvents.CONFIGURE.register(VBVRequiredMods::beganConfiguring);
        ServerConfigurationConnectionEvents.DISCONNECT.register((listener, server) -> {
            ConfigSession session = CONFIG_SESSIONS.remove(listener.getOwner().id());
            if (session != null) session.cancelTimeout();
        });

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
                loaded.enforce ? ", enforcing before join" : "", describe(loaded.mods));
        }
        return loaded;
    }

    // ---- Fabric API's registry sync ----

    /**
     * Fabric API's registry sync refuses any client that cannot handle its sync payload while the server has modded
     * registry entries - by disconnecting it during configuration, before this mod's own check can run. Marking those
     * registries optional makes Fabric let the client through, so the mods check here decides instead.
     *
     * <p>Only the registries Fabric would actually sync are touched, and only when the config allows it. A client that
     * cannot handle the extra entries may still show wrong content, which is why the switch can be turned off.</p>
     */
    private static void allowClientsWithoutRegistrySync() {
        if (!config.allowClientsWithoutRegistrySync) return;
        try {
            List<String> registries = new ArrayList<>();
            List<String> namespaces = new ArrayList<>();
            for (Registry<?> registry : BuiltInRegistries.REGISTRY) {
                RegistryAttributeHolder holder = RegistryAttributeHolder.get(registry.key());
                if (!holder.hasAttribute(RegistryAttribute.MODDED)) continue;
                registries.add(registry.key().identifier().toString());
                for (Identifier id : registry.keySet()) {
                    String namespace = id.getNamespace();
                    if (!"minecraft".equals(namespace) && !namespaces.contains(namespace)) namespaces.add(namespace);
                }
                holder.addAttribute(RegistryAttribute.OPTIONAL);
            }
            if (!registries.isEmpty()) {
                LOGGER.warn("Fabric API's registry sync would refuse a client without Fabric for these modded registries: "
                    + "{} (entries from: {}). They are marked optional so the client can join and the mods check decides; "
                    + "set \"allowClientsWithoutRegistrySync\": false to keep Fabric's protection.",
                    String.join(", ", registries), String.join(", ", namespaces));
            }
        } catch (Throwable t) {
            LOGGER.warn("Could not mark the modded registries optional; Fabric API may refuse clients without Fabric.", t);
        }
    }

    // ---- while the client is still configuring the connection ----

    private static void beganConfiguring(ServerConfigurationPacketListenerImpl listener, MinecraftServer server) {
        Config current = config;
        if (current.mods.isEmpty()) return;
        // A client re-configures during a server transfer and will not send a fresh list; never hold that up.
        if (ServerConfigurationNetworking.isReconfiguring(listener)) return;

        UUID id = listener.getOwner().id();
        ConfigSession session = new ConfigSession(id, listener);
        ConfigSession previous = CONFIG_SESSIONS.put(id, session);
        if (previous != null) previous.cancelTimeout();

        if (!current.enforce) return;

        if (listener instanceof FabricServerConfigurationPacketListenerImpl tasks) {
            tasks.addTask(session.task);
        }
        session.timeout = TIMER.schedule(() -> server.executeIfPossible(() -> configurationTimeout(id)),
            current.modsListTimeoutSeconds, TimeUnit.SECONDS);
    }

    private static void configurationList(ServerConfigurationPacketListenerImpl listener, String json) {
        ConfigSession session = CONFIG_SESSIONS.get(listener.getOwner().id());
        if (session == null || session.decided) return;
        ModsList.Result list = ModsList.parse(json);
        if (!list.ok()) {
            LOGGER.warn("Ignoring the mods list from {}: {}", session.name(), String.join(" ", list.problems()));
            return;
        }
        session.list = list;
        decideBeforeJoining(session);
    }

    /** The list arrived: either let the client finish configuring or stop it right here. */
    private static void decideBeforeJoining(ConfigSession session) {
        if (session.decided) return;
        session.decided = true;
        session.cancelTimeout();

        Config current = config;
        List<ModsCheck.Missing> missing = ModsCheck.check(current.mods, session.list);
        if (missing.isEmpty()) {
            LOGGER.info("{} has every required client mod.", session.name());
            session.complete();
            return;
        }

        LOGGER.info("{} is missing client mods: {}", session.name(), ModsCheck.summary(missing));
        if (current.enforce) {
            session.completed = true;
            session.listener.disconnect(Component.literal(kickMessage(missing)));
        } else {
            session.complete();
        }
    }

    /** No list arrived before the player would finish configuring: with enforcement on, refuse the connection. */
    private static void configurationTimeout(UUID id) {
        ConfigSession session = CONFIG_SESSIONS.get(id);
        if (session == null || session.decided) return;
        session.decided = true;
        if (!config.enforce) {
            session.complete();
            return;
        }

        session.completed = true;
        List<ModsCheck.Missing> missing = ModsCheck.check(config.mods, null);
        LOGGER.info("{} is missing client mods: {}", session.name(), ModsCheck.summary(missing));
        session.listener.disconnect(Component.literal(kickMessage(missing)));
    }

    // ---- joining and the play-phase list ----

    private static void joined(ServerPlayer player) {
        Session session = SESSIONS.computeIfAbsent(player.getUUID(), uuid -> new Session());
        ConfigSession configured = CONFIG_SESSIONS.remove(player.getUUID());
        if (configured != null && configured.list != null) session.list = configured.list;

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
        if (session != null) session.cancelCheck();
    }

    // ---- checking and telling the player ----

    private static void evaluate(ServerPlayer player, Session session) {
        Config current = config;
        if (current.mods.isEmpty() || canBypass(player)) return;

        List<ModsCheck.Missing> missing = ModsCheck.check(current.mods, session.list);
        if (missing.isEmpty()) {
            LOGGER.info("{} has every required client mod.", name(player));
            return;
        }

        if (!current.enforce) sendRequirement(player, current);
        LOGGER.info("{} is missing client mods: {}", name(player), ModsCheck.summary(missing));
        if (current.enforce) {
            player.connection.disconnect(Component.literal(kickMessage(missing)));
            LOGGER.info("Kicked {}: missing client mods: {}", name(player), ModsCheck.summary(missing));
        }
    }

    private static void sendRequirement(ServerPlayer player, Config current) {
        try {
            ServerPlayNetworking.send(player,
                new RequiredModsPayload(RequiredModsMessage.build(current.message, current.mods)));
        } catch (RuntimeException ex) {
            LOGGER.warn("Could not send the required mods message to {}.", name(player), ex);
        }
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
        allowClientsWithoutRegistrySync();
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

    /** What the mod remembers about one player while it is in the world. */
    private static final class Session {
        private ModsList.Result list;
        private ScheduledFuture<?> check;

        void cancelCheck() {
            if (check != null) {
                check.cancel(false);
                check = null;
            }
        }
    }

    /** One connection that is still configuring, and the task that holds it until its list has been judged. */
    private static final class ConfigSession {
        private final UUID id;
        private final ServerConfigurationPacketListenerImpl listener;
        private final WaitForModsTask task;
        private ModsList.Result list;
        private boolean decided;
        private boolean started;
        private boolean completed;
        private ScheduledFuture<?> timeout;

        private ConfigSession(UUID id, ServerConfigurationPacketListenerImpl listener) {
            this.id = id;
            this.listener = listener;
            this.task = new WaitForModsTask(this);
        }

        private String name() {
            return listener.getOwner().name();
        }

        /** The task became the current configuration task. */
        private void start() {
            started = true;
            if (decided) complete();
        }

        /** Lets the client finish configuring; only possible while the task is the current one. */
        private void complete() {
            if (completed || !started) return;
            completed = true;
            cancelTimeout();
            try {
                ((FabricServerConfigurationPacketListenerImpl) listener).completeTask(WaitForModsTask.KEY);
            } catch (RuntimeException ex) {
                LOGGER.warn("Could not finish the mods check for {}: {}", name(), ex.toString());
            }
        }

        private void cancelTimeout() {
            if (timeout != null) {
                timeout.cancel(false);
                timeout = null;
            }
        }
    }

    /** Sends nothing: it only keeps the connection in configuration until the client's list has been read. */
    private static final class WaitForModsTask implements ConfigurationTask {
        private static final Type KEY = new Type("vbv_required_mods:mods_list");
        private final ConfigSession session;

        private WaitForModsTask(ConfigSession session) {
            this.session = session;
        }

        @Override
        public void start(Consumer<Packet<?>> sender) {
            session.start();
        }

        @Override
        public Type type() {
            return KEY;
        }
    }
}

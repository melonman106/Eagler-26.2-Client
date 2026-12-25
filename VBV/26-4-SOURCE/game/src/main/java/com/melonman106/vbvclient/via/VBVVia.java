package com.melonman106.vbvclient.via;

import com.viaversion.viaversion.ViaAPIBase;
import com.viaversion.viaversion.ViaManagerImpl;
import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.ViaAPI;
import com.viaversion.viaversion.api.configuration.ViaVersionConfig;
import com.viaversion.viaversion.api.connection.UserConnection;
import com.viaversion.viaversion.api.platform.ViaInjector;
import com.viaversion.viaversion.api.platform.ViaPlatform;
import com.viaversion.viaversion.api.platform.ViaPlatformLoader;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.api.protocol.version.VersionType;
import com.viaversion.viaversion.commands.ViaCommandHandler;
import com.viaversion.viaversion.libs.fastutil.objects.ObjectLinkedOpenHashSet;
import com.viaversion.viaversion.libs.gson.JsonObject;
import com.viaversion.viaversion.protocol.ProtocolManagerImpl;
import io.netty.buffer.ByteBuf;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.SortedSet;
import java.util.logging.Logger;
import net.minecraft.SharedConstants;

/**
 * ViaVersion inside the VBV client (ported from Incari's client Via integration).
 *
 * <p>Via is started on first use (joining a server of another version), then shared by every
 * connection. The game speaks its own protocol; for each connection Via is told the server's
 * version, and translates both ways.
 *
 * <p>ViaVersion covers older servers back to 1.8. ViaBackwards is not loaded: the game is the
 * newest release, so there are no servers newer than it to translate to.
 */
public final class VBVVia {

    private static final Logger LOGGER = Logger.getLogger("Via");

    private static final Object LOCK = new Object();
    private static volatile boolean loaded;

    private VBVVia() {}

    private static int nativeProtocol() {
        return SharedConstants.getCurrentVersion().protocolVersion();
    }

    /** Whether Via can take the game to a server speaking {@code protocol}. */
    public static boolean supports(int protocol) {
        return protocol > 0 && (protocol == nativeProtocol() || versionFor(protocol) != null);
    }

    /**
     * The releases that speak {@code protocol}: "1.8-1.8.9", "1.20.3-1.20.4" and so on. The exact
     * release names come from the game files ({@link VBVReleases}); Via's own name is the fallback.
     * Needs no loading: the version tables are plain data.
     */
    public static String versionName(int protocol) {
        String exact = VBVReleases.label(protocol);
        if (exact != null) {
            return exact;
        }
        ProtocolVersion version = versionFor(protocol);
        return version == null ? null : version.getName();
    }

    /** Every release Via can join, newest first, as (protocol, name) pairs. */
    public static List<Release> releases() {
        List<Release> releases = new ArrayList<>();
        int nativeProtocol = nativeProtocol();
        for (ProtocolVersion version : ProtocolVersion.getProtocols()) {
            if (version.getVersionType() == VersionType.RELEASE
                    && version.getVersion() >= ProtocolVersion.v1_8.getVersion()
                    && version.getVersion() <= nativeProtocol) {
                String exact = VBVReleases.label(version.getVersion());
                releases.add(new Release(version.getVersion(), exact != null ? exact : version.getName()));
            }
        }
        releases.sort((a, b) -> Integer.compare(b.protocol(), a.protocol()));
        return releases;
    }

    /**
     * The protocol of the release a server names in words, as a kick message does: "1.8.8",
     * "1.20.4", "26.3", or "1.21.x" (the newest 1.21 release). Exact release names are read from
     * {@link VBVReleases}; Via's own list is the fallback. Returns -1 for a version Via can't join.
     */
    public static int protocolNamed(String version) {
        if (version == null || version.isEmpty()) {
            return -1;
        }
        int nativeProtocol = nativeProtocol();
        boolean anyPatch = version.endsWith(".x");
        String prefix = anyPatch ? version.substring(0, version.length() - 1) : version;
        String minor = anyPatch ? version.substring(0, version.length() - 2) : version;
        int best = anyPatch
                ? Math.max(VBVReleases.protocol(minor), VBVReleases.newest(prefix))
                : VBVReleases.protocol(version);
        if (best > nativeProtocol) {
            best = -1;
        }
        for (ProtocolVersion candidate : ProtocolVersion.getProtocols()) {
            if (candidate.getVersionType() != VersionType.RELEASE
                    || candidate.getVersion() < ProtocolVersion.v1_8.getVersion()
                    || candidate.getVersion() > nativeProtocol()) {
                continue;
            }
            for (String included : candidate.getIncludedVersions()) {
                boolean matches =
                        anyPatch ? included.equals(minor) || included.startsWith(prefix) : included.equals(version);
                if (matches && candidate.getVersion() > best) {
                    best = candidate.getVersion();
                }
            }
        }
        return best;
    }

    /** A release a server can speak. */
    public record Release(int protocol, String name) {}

    private static ProtocolVersion versionFor(int protocol) {
        if (protocol <= 0 || protocol > nativeProtocol() || !ProtocolVersion.isRegistered(VersionType.RELEASE, protocol)) {
            return null;
        }
        ProtocolVersion version = ProtocolVersion.getProtocol(VersionType.RELEASE, protocol);
        return version.getVersion() >= ProtocolVersion.v1_8.getVersion() ? version : null;
    }

    /**
     * Starts Via if it isn't running, with what a connection to {@code serverProtocol} needs. Loads
     * mapping data, so it takes a while the first time: call it off the game's main thread, as the
     * connect screen's connector thread does.
     *
     * @throws IllegalArgumentException if Via can't reach {@code serverProtocol}
     */
    public static void load(int serverProtocol) {
        ProtocolVersion target = versionFor(serverProtocol);
        if (target == null) {
            throw new IllegalArgumentException("Via can't translate to protocol " + serverProtocol);
        }
        synchronized (LOCK) {
            if (!loaded) {
                start();
                loaded = true;
            }
        }
        awaitMappings();
    }

    /**
     * Waits for Via's mapping data, which it loads on its own pool: the connection's handshake
     * would otherwise wait for it on the network thread.
     */
    private static void awaitMappings() {
        ProtocolManagerImpl protocols = (ProtocolManagerImpl) Via.getManager().getProtocolManager();
        while (!protocols.hasLoadedMappings() && !protocols.checkForMappingCompletion(true)) {
            try {
                Thread.sleep(10);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted while Via loaded its mappings", e);
            }
        }
    }

    /**
     * Starts Via, or finishes a start that failed partway. {@code Via.init} takes a manager once per
     * session and refuses another, so a retry carries on with the manager it already has.
     */
    private static void start() {
        long started = System.currentTimeMillis();
        if (!Via.isLoaded()) {
            Via.init(newManager());
        }
        ViaManagerImpl manager = (ViaManagerImpl) Via.getManager();
        if (!manager.isInitialized()) {
            manager.getPlatform().getConf().reload();
            manager.init();
        }
        manager.onServerLoaded();
        ProtocolManagerImpl protocols = (ProtocolManagerImpl) manager.getProtocolManager();
        // A client can take any path to a server, however long.
        protocols.setMaxProtocolPathSize(Integer.MAX_VALUE);
        protocols.setMaxPathDeltaIncrease(-1);
        protocols.refreshVersions();
        LOGGER.info("Via " + manager.getPlatform().getPluginVersion() + " started in "
                + (System.currentTimeMillis() - started) + " ms");
    }

    /** A manager for this client's Via, not yet given to {@code Via.init}. */
    static ViaManagerImpl newManager() {
        File folder = new File("vbv-via");
        return ViaManagerImpl.builder()
                .platform(new Platform(folder))
                .injector(new Injector())
                .loader(new Loader())
                .commandHandler(new ViaCommandHandler(false))
                .build();
    }

    /** Via's view of this client: a proxy in front of servers of every version. */
    private static final class Platform implements ViaPlatform<UserConnection> {

        private final File folder;
        private final ViaVersionConfig config;
        private final ViaAPI<UserConnection> api = new ViaAPIBase<>() {
            @Override
            public ProtocolVersion getPlayerProtocolVersion(UserConnection player) {
                return player.getProtocolInfo().protocolVersion();
            }

            @Override
            public void sendRawPacket(UserConnection player, ByteBuf packet) {
                player.scheduleSendRawPacket(packet);
            }
        };

        Platform(File folder) {
            this.folder = folder;
            this.config = new VBVViaSettings.ViaVersionConfig(new File(folder, "viaversion.yml"), LOGGER);
        }

        @Override
        public Logger getLogger() {
            return LOGGER;
        }

        @Override
        public String getPlatformName() {
            return "VBV";
        }

        @Override
        public String getPlatformVersion() {
            return "2.0.0";
        }

        @Override
        public boolean isProxy() {
            return true;
        }

        @Override
        public ViaAPI<UserConnection> getApi() {
            return api;
        }

        @Override
        public ViaVersionConfig getConf() {
            return config;
        }

        @Override
        public File getDataFolder() {
            return folder;
        }
    }

    /** Nothing to inject: VBV adds Via to each connection's pipeline itself ({@link VBVViaPipeline}). */
    private static final class Injector implements ViaInjector {

        @Override
        public void inject() {}

        @Override
        public void uninject() {}

        @Override
        public ProtocolVersion getServerProtocolVersion() {
            return getServerProtocolVersions().first();
        }

        /** Every version: the server behind each connection is whichever one it names. */
        @Override
        public SortedSet<ProtocolVersion> getServerProtocolVersions() {
            SortedSet<ProtocolVersion> versions = new ObjectLinkedOpenHashSet<>();
            versions.addAll(ProtocolVersion.getProtocols());
            return versions;
        }

        @Override
        public String getEncoderName() {
            return VBVViaPipeline.ENCODER;
        }

        @Override
        public String getDecoderName() {
            return VBVViaPipeline.DECODER;
        }

        @Override
        public JsonObject getDump() {
            return new JsonObject();
        }
    }

    /** Registers the connection's server version with Via, in place of Via's own guess. */
    private static final class Loader implements ViaPlatformLoader {

        @Override
        public void load() {
            Via.getManager().getProviders().use(com.viaversion.viaversion.api.protocol.version.VersionProvider.class,
                    new VBVViaServerVersions());
        }

        @Override
        public void unload() {}
    }
}

package com.melonman106.vbvclient.via;

import com.viaversion.viaversion.api.Via;
import com.viaversion.viaversion.api.data.FullMappings;
import com.viaversion.viaversion.api.data.MappingData;
import com.viaversion.viaversion.api.protocol.ProtocolManager;
import com.viaversion.viaversion.api.protocol.ProtocolPathEntry;
import com.viaversion.viaversion.api.protocol.version.ProtocolVersion;
import com.viaversion.viaversion.util.Key;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.SharedConstants;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;

/**
 * Keeps the game's own client-side data in line with the server version Via translates to.
 *
 * <p>The game always runs its own registries (items, blocks, entities, sounds, ...), so a list or
 * suggestion built locally would otherwise offer content that the server version does not have, or
 * offer it under a name that version has since renamed. Via's protocol mappings know every registry
 * identifier of every version they translate between: walking a native identifier down the
 * connection's protocol path gives the name the server version knows, or shows that the identifier
 * was added later. That is used to hide and rename command suggestions the server cannot accept
 * ({@link #remap(ResourceKey, Identifier)}, {@link #exists(ResourceKey, Identifier)},
 * {@link #filter(ResourceKey, Collection)}). The attack cooldown and sword sweep attacks are turned
 * off for pre-1.9 servers, which do not have them ({@link #attackCooldown()}).
 *
 * <p>The active server protocol is set when the player enters a world (the play listener is built
 * from the server's {@code ServerData}); 0 means no Via translation, so every check passes.
 */
public final class VBVViaSync {

    /** Protocol of Minecraft 1.9: the first release with the attack cooldown and sweep attacks. */
    private static final int FIRST_COOLDOWN_PROTOCOL = ProtocolVersion.v1_9.getVersion();

    /** Cache marker for an identifier the server version does not have. */
    private static final Identifier ABSENT = Identifier.parse("vbv:absent");

    /** Server protocol of the world being played, or 0 when Via is not translating it. */
    private static volatile int activeProtocol;

    /** Registry answers already worked out for the active protocol. */
    private static final Map<ResourceKey<? extends Registry<?>>, Map<Identifier, Identifier>> RESOLVED = new ConcurrentHashMap<>();

    private VBVViaSync() {}

    /**
     * The player entered a world whose connection translates to {@code protocol} (0 for none or
     * the game's own protocol). Drops the answers cached for the previous connection.
     */
    public static void onJoined(int protocol) {
        int value = protocol > 0 && protocol != SharedConstants.getCurrentVersion().protocolVersion() ? protocol : 0;
        if (activeProtocol != value) {
            activeProtocol = value;
            RESOLVED.clear();
        }
    }

    /** Whether the current connection translates to an older server version. */
    public static boolean active() {
        return activeProtocol > 0;
    }

    /** Whether the server version has the attack cooldown and sweep attacks (1.9 and newer). */
    public static boolean attackCooldown() {
        int protocol = activeProtocol;
        return protocol <= 0 || protocol >= FIRST_COOLDOWN_PROTOCOL;
    }

    /**
     * The identifier the server version knows for {@code identifier}, or null when that version does
     * not have the entry. Returns {@code identifier} itself when Via is not active, when the entry is
     * not in the {@code minecraft} namespace, when the registry has no Via identifier mappings, or
     * when the server version is not known.
     */
    public static Identifier remap(ResourceKey<? extends Registry<?>> registry, Identifier identifier) {
        int target = activeProtocol;
        if (target <= 0 || registry == null || identifier == null) {
            return identifier;
        }
        if (!"minecraft".equals(identifier.getNamespace())) {
            return identifier;
        }
        int kind = kindOf(registry);
        if (kind < 0) {
            return identifier;
        }
        Map<Identifier, Identifier> answers = RESOLVED.get(registry);
        if (answers == null) {
            answers = new ConcurrentHashMap<>();
            Map<Identifier, Identifier> known = RESOLVED.putIfAbsent(registry, answers);
            if (known != null) {
                answers = known;
            }
        }
        Identifier cached = answers.get(identifier);
        if (cached != null) {
            return cached == ABSENT ? null : cached;
        }
        Identifier answer = lookup(target, kind, identifier);
        answers.put(identifier, answer == null ? ABSENT : answer);
        return answer;
    }

    /** Whether {@code identifier} of {@code registry} exists on the server version. */
    public static boolean exists(ResourceKey<? extends Registry<?>> registry, Identifier identifier) {
        return remap(registry, identifier) != null;
    }

    /** The identifiers of {@code registry} that exist on the server version, under its names. */
    public static Collection<Identifier> filter(ResourceKey<? extends Registry<?>> registry, Collection<Identifier> identifiers) {
        if (activeProtocol <= 0) {
            return identifiers;
        }
        List<Identifier> kept = new ArrayList<>(identifiers.size());
        for (Identifier identifier : identifiers) {
            Identifier mapped = remap(registry, identifier);
            if (mapped != null) {
                kept.add(mapped);
            }
        }
        return kept;
    }

    private static Identifier lookup(int targetProtocol, int kind, Identifier identifier) {
        List<ProtocolPathEntry> path;
        try {
            ProtocolManager protocols = Via.getManager().getProtocolManager();
            if (protocols == null) {
                return identifier;
            }
            path = protocols.getProtocolPath(SharedConstants.getCurrentVersion().protocolVersion(), targetProtocol);
        } catch (RuntimeException | LinkageError failure) {
            return identifier;
        }
        if (path == null) {
            return identifier;
        }
        try {
            String name = identifier.getPath();
            for (ProtocolPathEntry entry : path) {
                MappingData data = entry.protocol().getMappingData();
                if (data == null) {
                    // No registry changes in this protocol (e.g. 26.4 -> 26.4.1).
                    continue;
                }
                FullMappings mappings = mappings(data, kind);
                if (mappings == null) {
                    // No identifier tables for this registry on this hop: stop guessing, keep the entry.
                    return identifier;
                }
                Key older = mappings.keyFromMappedKey(name);
                if (older == null) {
                    // Added in a later version: the server version does not have it.
                    return null;
                }
                name = older.toString();
            }
            if (name.equals(identifier.getPath()) || name.equals(identifier.toString())) {
                return identifier;
            }
            Identifier mapped = Identifier.tryParse(name);
            return mapped != null ? mapped : identifier;
        } catch (RuntimeException | LinkageError failure) {
            return identifier;
        }
    }

    /** Registry kinds Via keeps identifier tables for; -1 for anything else. */
    private static int kindOf(ResourceKey<? extends Registry<?>> registry) {
        if (Registries.ITEM.equals(registry)) {
            return 0;
        }
        if (Registries.BLOCK.equals(registry)) {
            return 1;
        }
        if (Registries.ENTITY_TYPE.equals(registry)) {
            return 2;
        }
        if (Registries.SOUND_EVENT.equals(registry)) {
            return 3;
        }
        if (Registries.PARTICLE_TYPE.equals(registry)) {
            return 4;
        }
        if (Registries.DATA_COMPONENT_TYPE.equals(registry)) {
            return 5;
        }
        if (Registries.ATTRIBUTE.equals(registry)) {
            return 6;
        }
        return -1;
    }

    private static FullMappings mappings(MappingData data, int kind) {
        switch (kind) {
            case 0:
                return data.getFullItemMappings();
            case 1:
                return data.getFullBlockMappings();
            case 2:
                return data.getEntityMappings();
            case 3:
                return data.getFullSoundMappings();
            case 4:
                return data.getParticleMappings();
            case 5:
                return data.getDataComponentSerializerMappings();
            case 6:
                return data.getAttributeMappings();
            default:
                return null;
        }
    }
}

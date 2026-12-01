package com.melonman106.vbvclient.mods;

import com.melonman106.vbvclient.VBVWorldMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

/**
 * Handles the server's {@code vbvclient:mod_data} messages: the general bridge from a server plugin to an imported mod.
 *
 * <p>A message is only applied when the mod it names is loaded, allowed on this server by the player's per-server rule,
 * and declared that kind in {@code info.json} {@code "server"}. The message then shows a HUD panel, shows a chat or
 * action-bar line, raises one of the mod's interop channels (which runs the mod's client-safe listeners), sets the world
 * map palette, adds map chunks, or clears what that mod pushed. A server can never run a command, place a block or hand
 * out an item this way.</p>
 *
 * <p>Map chunks are fed into the client's existing explored world map ({@link VBVWorldMap}), so a server that sends an
 * area lets the map show it without the player walking there. That is one example of the bridge; the same channel
 * carries any other per-mod message a plugin wants to define.</p>
 */
public final class ModServerHandler {
    private static final Set<String> WARNED = new HashSet<>();
    /** The last palette each mod sent (index to colour), needed to read its chunks. */
    private static final Map<String, int[]> PALETTES = new HashMap<>();
    /** A server may not flood the map: at most this many chunks a second, and this many in one session. */
    private static final int MAX_CHUNKS_PER_SECOND = 1024;
    private static final int MAX_CHUNKS_PER_SESSION = 8_192;
    private static final long MAP_SAVE_INTERVAL_MS = 2000L;
    private static long chunkWindowAt;
    private static int chunkWindow;
    private static int chunksThisSession;
    private static boolean mapDirty;
    private static long lastMapSave;

    private ModServerHandler() {}

    /** Called from {@code ClientCommonPacketListenerImpl.handleCustomPayload} (see {@code patch_mods_net_hooks.py}). */
    public static void receive(ModServerPayload payload) {
        if (payload != null) receive(payload.json());
    }

    private static void receive(String json) {
        try {
            ModServerMessages.Result parsed = ModServerMessages.parse(json);
            if (!parsed.problems().isEmpty()) {
                // Exactly one bad part drops the whole payload, so a half-read message can never paint half a map.
                warn("a server mod_data message was dropped: " + String.join(" ", parsed.problems()));
                return;
            }
            for (ModServerMessages.Message message : parsed.messages()) apply(message);
        } catch (Throwable t) {
            warn("a server mod_data message could not be read: " + t);
        }
    }

    private static void apply(ModServerMessages.Message message) {
        ModPackage pkg = loaded(message.modId());
        if (pkg == null) {
            warn("a server sent a mod_data message for \"" + message.modId() + "\", which is not loaded.");
            return;
        }
        if (!ModServerContext.allowedHere(message.modId())) return;
        if (!ModServerMessages.accepts(pkg, message.type())) {
            warn("mod \"" + message.modId() + "\" does not accept server \"" + message.type()
                + "\" messages (add it to info.json \"server\").");
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null) return;
        minecraft.execute(() -> {
            try {
                switch (message.type()) {
                    case "hud": {
                        ModServerHud.set(message.modId(), message.title(), message.lines());
                        break;
                    }
                    case "message": {
                        if (minecraft.player != null) {
                            if (message.actionbar()) minecraft.player.sendOverlayMessage(Component.literal(message.lines().get(0)));
                            else minecraft.player.sendSystemMessage(Component.literal(message.lines().get(0)));
                        }
                        break;
                    }
                    case "channel": {
                        ModClientRuntime.raise(message.modId(), message.channel(), message.value());
                        break;
                    }
                    case "palette": {
                        PALETTES.put(message.modId(), message.palette());
                        break;
                    }
                    case "chunks": {
                        if (minecraft.level == null) break;
                        long now = System.currentTimeMillis();
                        if (now - chunkWindowAt >= 1000L) {
                            chunkWindowAt = now;
                            chunkWindow = 0;
                        }
                        if (chunkWindow + message.chunks().size() > MAX_CHUNKS_PER_SECOND
                            || chunksThisSession + message.chunks().size() > MAX_CHUNKS_PER_SESSION) {
                            warn("mod \"" + message.modId() + "\" sent too many map chunks; the rest were skipped.");
                            break;
                        }
                        chunkWindow += message.chunks().size();
                        chunksThisSession += message.chunks().size();
                        int[] palette = PALETTES.get(message.modId());
                        if (palette == null) {
                            warn("mod \"" + message.modId() + "\" sent map chunks before its palette; they were skipped.");
                            break;
                        }
                        String world = VBVWorldMap.worldKey(minecraft);
                        String dimension = minecraft.level.dimension().identifier().toString();
                        int added = 0;
                        int elsewhere = 0;
                        int unreadable = 0;
                        for (ModServerMessages.Chunk chunk : message.chunks()) {
                            // The map holds the world the player is in; a chunk for another dimension is not this world.
                            if (!chunk.dimension().equals(dimension)) {
                                elsewhere++;
                                continue;
                            }
                            int[] colours = ModMapData.colors(chunk.cells(), palette);
                            if (colours == null) {
                                unreadable++;
                                continue;
                            }
                            VBVWorldMap.ingestChunk(world, chunk.x(), chunk.z(), colours);
                            added++;
                        }
                        if (elsewhere > 0) {
                            warn("mod \"" + message.modId() + "\" sent map chunks for another dimension; they were skipped.");
                        }
                        if (unreadable > 0) {
                            warn("mod \"" + message.modId() + "\" sent map chunks with a colour index outside its palette; they were skipped.");
                        }
                        if (added > 0) {
                            mapDirty = true;
                            flushMapIfDue();
                        }
                        break;
                    }
                    case "clear": {
                        ModServerHud.clear(message.modId());
                        PALETTES.remove(message.modId());
                        break;
                    }
                    default:
                        break;
                }
            } catch (Throwable t) {
                warn("a server mod_data message from mod \"" + message.modId() + "\" failed: " + t);
            }
        });
    }

    private static ModPackage loaded(String modId) {
        for (ModPackage pkg : ModBootstrap.loaded()) {
            if (pkg.manifest.id.equals(modId)) return pkg;
        }
        return null;
    }

    private static void warn(String message) {
        if (WARNED.size() < 100 && WARNED.add(message)) System.err.println("[VBV mods] " + message);
    }

    /**
     * Saves the chunks a server sent, if the last save was long enough ago. Called after a batch and from the frame
     * path ({@link ModHud#render}), so a slow stream of chunks is not a map write per message.
     */
    public static void flushMapIfDue() {
        if (!mapDirty) return;
        long now = System.currentTimeMillis();
        if (lastMapSave != 0 && now - lastMapSave < MAP_SAVE_INTERVAL_MS) return;
        VBVWorldMap.flushIngested();
        mapDirty = false;
        lastMapSave = now;
    }

    /** Drops everything a server pushed (a new world or leaving a server). */
    public static void reset() {
        // Save the chunks the previous server sent before their counters are dropped, and forget its channel cooldowns.
        if (mapDirty) {
            VBVWorldMap.flushIngested();
            mapDirty = false;
        }
        ModClientRuntime.reset();
        ModServerHud.clearAll();
        synchronized (PALETTES) {
            PALETTES.clear();
        }
        chunkWindowAt = 0;
        chunkWindow = 0;
        chunksThisSession = 0;
        mapDirty = false;
        lastMapSave = 0;
    }
}

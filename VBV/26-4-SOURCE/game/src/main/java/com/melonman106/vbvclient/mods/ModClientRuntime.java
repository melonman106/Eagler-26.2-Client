package com.melonman106.vbvclient.mods;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.TagKey;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;

/**
 * What a client mod does when a server raises one of its interop channels. A server cannot run a mod's game actions:
 * the client is not the authority for items, blocks or damage, and a server would not accept a client's word for it
 * anyway. So a channel received from a server runs only the actions that are the client's own business: a chat or
 * action-bar line, a title, a sound, a particle, and changing the mod's own interop values. Everything else is listed
 * once in the log as "not available from a server".
 *
 * <p>The listener's rules are the same as everywhere else: its {@code if} conditions are checked against the player
 * and the world around them, its cooldown and the per-tick budget still apply, and {@code {value}} in a message or a
 * title is replaced with the value the server sent on the channel. The same channels raised by another imported mod go
 * through the full server-side runtime instead ({@code ModEventRuntime}), so mod-to-mod interaction is not limited to
 * this list.</p>
 */
public final class ModClientRuntime {
    private static final Set<String> WARNED = new HashSet<>();
    private static final Map<String, PerMod> DISPATCHERS = new LinkedHashMap<>();
    private static boolean built;
    private static int depth;

    private ModClientRuntime() {}

    /** A mod, its listeners and whether it opted into server channels. */
    private record PerMod(ModPackage pkg, EventDispatcher dispatcher) {}

    /**
     * One dispatcher per mod, so a mod that is not allowed on this server keeps its cooldowns, and so the server
     * opt-in ({@code info.json} {@code "server"}) can be checked before any of its listeners run.
     */
    private static void build() {
        built = true;
        for (ModPackage pkg : ModBootstrap.loaded()) {
            List<ModEvents.Binding> listeners = new ArrayList<>();
            for (ModEvents.Binding binding : pkg.allEvents()) {
                if (binding.event() == ModEvents.Event.INTEROP_MESSAGE) listeners.add(binding);
            }
            if (!listeners.isEmpty()) {
                DISPATCHERS.put(pkg.manifest.id, new PerMod(pkg,
                    new EventDispatcher(List.of(new EventDispatcher.ModRules(pkg.manifest.id, true, 0, listeners)))));
            }
        }
    }

    /**
     * Runs every listener of a channel: the {@code if} conditions against the local player, then the client-safe
     * actions. One level of forwarding is allowed, so a listener can raise another channel without a loop.
     */
    public static void raise(String modId, String channel, String value) {
        if (channel == null || depth > 1) return;
        if (!built) build();
        if (DISPATCHERS.isEmpty()) return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft == null || minecraft.player == null || minecraft.level == null) return;
        depth++;
        try {
            ClientCtx ctx = new ClientCtx(minecraft, value);
            BlockPos at = minecraft.player.blockPosition();
            for (PerMod entry : DISPATCHERS.values()) {
                // Only a mod that opted into server channels is driven by one, and only while the player allows it here.
                if (!ModServerMessages.accepts(entry.pkg(), "channel")) continue;
                if (!ModServerContext.allowedHere(entry.pkg().manifest.id)) continue;
                entry.dispatcher().fire(ModEvents.Event.INTEROP_MESSAGE, channel, minecraft.player.getUUID().toString(),
                    minecraft.level.getGameTime(), at.getX(), at.getY(), at.getZ(), ctx, ctx);
            }
        } catch (Throwable t) {
            warn("a server channel (" + channel + ") could not run: " + t);
        } finally {
            depth--;
        }
    }

    /** Forgets every client channel dispatcher, so a new world starts with fresh cooldowns and budgets. */
    public static void reset() {
        DISPATCHERS.clear();
        built = false;
        depth = 0;
    }

    private static void warn(String message) {
        if (WARNED.size() < 100 && WARNED.add(message)) System.err.println("[VBV mods] " + message);
    }

    /** The player and the world around them, plus the client-safe actions. */
    private static final class ClientCtx implements EventDispatcher.Env, EventDispatcher.Sink {
        private final Minecraft minecraft;
        private final ClientLevel level;
        private final LocalPlayer player;
        private final String value;

        ClientCtx(Minecraft minecraft, String value) {
            this.minecraft = minecraft;
            this.level = minecraft.level;
            this.player = minecraft.player;
            this.value = value == null ? "" : value;
        }

        private BlockPos where() {
            return player.blockPosition();
        }

        // ---- Env ----

        @Override public double random() { return level.getRandom().nextDouble(); }
        @Override public boolean sneaking() { return player.isShiftKeyDown(); }
        @Override public String dimension() { return level.dimension().identifier().toString(); }

        @Override
        public boolean biomeIs(String idOrTag) {
            try {
                Holder<net.minecraft.world.level.biome.Biome> biome = level.getBiome(where());
                if (idOrTag.startsWith("#")) return biome.is(TagKey.create(Registries.BIOME, Identifier.parse(idOrTag.substring(1))));
                return biome.is(Identifier.parse(idOrTag));
            } catch (RuntimeException ex) {
                return false;
            }
        }

        @Override public boolean isDay() { return level.isBrightOutside(); }
        @Override public String weather() { return level.isThundering() ? "thunder" : level.isRaining() ? "rain" : "clear"; }
        @Override public int blockY() { return where().getY(); }

        @Override
        public boolean holdingIs(String idOrTag) {
            return holds(player.getMainHandItem(), idOrTag);
        }

        @Override public double healthFraction() {
            float max = player.getMaxHealth();
            return max <= 0 ? 1.0 : Math.max(0.0, Math.min(1.0, player.getHealth() / max));
        }

        @Override public boolean subjectInTag(String tag) { return false; }
        @Override public int light() { return level.getMaxLocalRawBrightness(where()); }

        @Override
        public boolean blockBelowIs(String idOrTag) {
            try {
                BlockState below = level.getBlockState(where().below());
                if (idOrTag.startsWith("#")) {
                    String tag = idOrTag.substring(1);
                    if (below.is(TagKey.create(Registries.BLOCK, Identifier.parse(tag)))) return true;
                    Block block = below.getBlock();
                    Identifier key = BuiltInRegistries.BLOCK.getKey(block);
                    return key != null && inModTag("blocks", tag, key.toString());
                }
                Block block = BuiltInRegistries.BLOCK.getValue(Identifier.parse(idOrTag));
                return block != null && below.is(block);
            } catch (RuntimeException ex) {
                return false;
            }
        }

        @Override
        public boolean offhandIs(String idOrTag) {
            return holds(player.getOffhandItem(), idOrTag);
        }

        private boolean holds(ItemStack stack, String idOrTag) {
            if (stack.isEmpty()) return false;
            try {
                Identifier key = BuiltInRegistries.ITEM.getKey(stack.getItem());
                if (idOrTag.startsWith("#")) {
                    String tag = idOrTag.substring(1);
                    if (stack.is(TagKey.create(Registries.ITEM, Identifier.parse(tag)))) return true;
                    return key != null && inModTag("items", tag, key.toString());
                }
                return key != null && key.toString().equals(idOrTag);
            } catch (RuntimeException ex) {
                return false;
            }
        }

        /** A tag from a mod's tags.json or from a #vbvinterop group, after the game's own tags had no match. */
        private static boolean inModTag(String kind, String tag, String id) {
            if (tag == null || tag.isEmpty() || id == null) return false;
            try {
                ModTags.Index index = ModBootstrap.tags();
                return index != null && index.member(kind, tag, id);
            } catch (Throwable t) {
                return false;
            }
        }

        @Override public boolean offhandEmpty() { return player.getOffhandItem().isEmpty(); }
        @Override public boolean inWater() { return player.isInWater(); }
        @Override public boolean onGround() { return player.onGround(); }
        @Override public boolean otherEntityIs(String idOrTag) { return false; }

        @Override
        public boolean hasEffect(String id) {
            try {
                MobEffect effect = BuiltInRegistries.MOB_EFFECT.getValue(Identifier.parse(id));
                return effect != null && player.hasEffect(BuiltInRegistries.MOB_EFFECT.wrapAsHolder(effect));
            } catch (RuntimeException ex) {
                return false;
            }
        }

        @Override public double value(String key) { return ModInteropRuntime.number(key, 0.0); }
        @Override public String valueText(String key) { return ModInteropRuntime.text(key); }
        @Override public String channelValue() { return value; }

        // ---- Sink ----

        @Override public void command(String modId, String command, int level) { unavailable(ModEvents.Kind.COMMAND); }
        @Override public void effect(ModEvents.Action action) { unavailable(action.kind()); }
        @Override public void give(ModEvents.Action action) { unavailable(action.kind()); }
        @Override public void damage(ModEvents.Action action) { unavailable(action.kind()); }
        @Override public void velocity(ModEvents.Action action) { unavailable(action.kind()); }
        @Override public void damageItem(int amount) { unavailable(ModEvents.Kind.DAMAGE_ITEM); }
        @Override public void consumeItem(int amount) { unavailable(ModEvents.Kind.CONSUME_ITEM); }
        @Override public void heal(ModEvents.Action action) { unavailable(action.kind()); }
        @Override public void feed(ModEvents.Action action) { unavailable(action.kind()); }
        @Override public void clearEffects(ModEvents.Action action) { unavailable(action.kind()); }
        @Override public void ignite(ModEvents.Action action) { unavailable(action.kind()); }
        @Override public void xp(int amount) { unavailable(ModEvents.Kind.XP); }
        @Override public void cooldown(int ticks) { }

        @Override
        public void message(ModEvents.Action action) {
            if (action.text() == null) return;
            if (action.flag()) player.sendOverlayMessage(Component.literal(action.text()));
            else player.sendSystemMessage(Component.literal(action.text()));
        }

        @Override
        public void title(ModEvents.Action action) {
            if (minecraft.gui == null || minecraft.gui.hud == null) return;
            minecraft.gui.hud.setTimes(10, 70, 20);
            if (action.text() != null) minecraft.gui.hud.setTitle(Component.literal(action.text()));
            if (action.id() != null) minecraft.gui.hud.setSubtitle(Component.literal(action.id()));
        }

        @Override
        public void sound(ModEvents.Action action) {
            try {
                SoundEvent sound = BuiltInRegistries.SOUND_EVENT.getValue(Identifier.parse(action.id()));
                if (sound != null) {
                    level.playLocalSound(player.getX(), player.getY(), player.getZ(), sound, SoundSource.PLAYERS,
                        action.volume(), action.pitch(), false);
                }
            } catch (RuntimeException ex) {
                warn("a server channel named a sound that does not exist (" + action.id() + ").");
            }
        }

        @Override
        public void particle(ModEvents.Action action) {
            try {
                ParticleType<?> type = BuiltInRegistries.PARTICLE_TYPE.getValue(Identifier.parse(action.id()));
                if (!(type instanceof ParticleOptions options)) return;
                double spread = action.volume();
                for (int i = 0; i < action.amount(); i++) {
                    level.addParticle(options,
                        player.getX() + (level.getRandom().nextDouble() - 0.5) * spread,
                        player.getY() + 1.0 + (level.getRandom().nextDouble() - 0.5) * spread,
                        player.getZ() + (level.getRandom().nextDouble() - 0.5) * spread,
                        0.0, 0.0, 0.0);
                }
            } catch (RuntimeException ex) {
                warn("a server channel named a particle that does not exist (" + action.id() + ").");
            }
        }

        @Override
        public void setValue(String modId, String key, double amount, boolean add) {
            ModInteropRuntime.write(modId, key, amount, add);
        }

        @Override
        public void interop(String channel, String value) {
            ModClientRuntime.raise(null, channel, value);
        }

        @Override public void warn(String message) { ModClientRuntime.warn(message); }

        private void unavailable(ModEvents.Kind kind) {
            warn("a client-side channel asked for \"" + kind.name().toLowerCase(Locale.ROOT)
                + "\", which only the server can do; it was skipped.");
        }
    }
}

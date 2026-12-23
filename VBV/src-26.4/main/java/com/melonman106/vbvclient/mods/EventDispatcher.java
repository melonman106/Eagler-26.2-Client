package com.melonman106.vbvclient.mods;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Decides which event bindings fire and in what order their actions run. The game side supplies the facts through
 * {@link Env} and performs the actions through {@link Sink}; everything in between (matching targets, spacing out tick
 * events, conditions, cooldowns, the command checks, the per-mod action budgets and the nesting limit) lives here so it
 * can be tested on a plain JVM. No game classes are used.
 *
 * <p>Bindings are notifications: they run after the game's own action and never change it. Everything is meant to run
 * on one thread (the server).</p>
 */
public final class EventDispatcher {
    /** An event caused by a command (a summon that raises mob_spawn, say) may nest this deep and no deeper. */
    public static final int MAX_DEPTH = 4;
    public static final int COMMANDS_PER_TICK = 20;
    public static final int COMMANDS_PER_SECOND = 200;
    public static final int ACTIONS_PER_TICK = 200;

    private static final int PRUNE_AT = 8192;

    /** One mod's rules, with what the player allowed. {@code commandLevel} is clamped to 0..2 before use. */
    public record ModRules(String modId, boolean commandsAllowed, int commandLevel, List<ModEvents.Binding> bindings) {}

    /** The facts about the moment an event happened. */
    public interface Env {
        /** A number from 0 (inclusive) to 1 (exclusive). */
        double random();
        boolean sneaking();
        String dimension();
        /** True when the biome at the event is {@code idOrTag} ("minecraft:plains" or "#minecraft:is_forest"). */
        boolean biomeIs(String idOrTag);
        boolean isDay();
        /** "clear", "rain" or "thunder". */
        String weather();
        int blockY();
        /** True when the actor's held item is {@code idOrTag}. */
        boolean holdingIs(String idOrTag);
        /** Current health as a fraction of the maximum (1 for something that has no health). */
        double healthFraction();
        /** True when the event's subject (item, block or mob) is in the tag. {@code tag} has no leading "#". */
        boolean subjectInTag(String tag);
        /** The light level at the event's position. */
        int light();
        /** True when the block below the event's position is {@code idOrTag}. */
        boolean blockBelowIs(String idOrTag);
        /** True when the actor's off hand holds {@code idOrTag}. */
        boolean offhandIs(String idOrTag);
        /** True when the actor's off hand holds nothing. */
        boolean offhandEmpty();
        boolean inWater();
        boolean onGround();
        /** True when the other party (the one hit, the attacker) is {@code idOrTag}. */
        boolean otherEntityIs(String idOrTag);
        /** True when the actor has the effect {@code id}. */
        boolean hasEffect(String id);
        /** An interop value as a number; 0 when it is not published. */
        double value(String key);
        /** An interop value as text; "" when it is not published. */
        String valueText(String key);
        /** The value a channel carried, for {@code {value}} in a message or title; "" for other events. */
        default String channelValue() { return ""; }
    }

    /** What the game does for each kind of action. */
    public interface Sink {
        void command(String modId, String command, int level);
        void effect(ModEvents.Action action);
        void give(ModEvents.Action action);
        void message(ModEvents.Action action);
        void sound(ModEvents.Action action);
        void particle(ModEvents.Action action);
        void damage(ModEvents.Action action);
        void velocity(ModEvents.Action action);
        void damageItem(int amount);
        void consumeItem(int amount);
        void heal(ModEvents.Action action);
        void feed(ModEvents.Action action);
        void clearEffects(ModEvents.Action action);
        void ignite(ModEvents.Action action);
        void xp(int amount);
        void title(ModEvents.Action action);
        void cooldown(int ticks);
        void setValue(String modId, String key, double amount, boolean add);
        void interop(String channel, String value);
        /** Something was refused or limited; shown once in the log. */
        void warn(String message);
    }

    private record Entry(ModRules rules, ModEvents.Binding binding) {}

    private static final class Budget {
        long tick = Long.MIN_VALUE;
        int actions;
        int commands;
        long window = Long.MIN_VALUE;
        int windowCommands;
        boolean warned;

        void roll(long now) {
            if (now != tick) {
                tick = now;
                actions = 0;
                commands = 0;
            }
            long currentWindow = Math.floorDiv(now, 20L);
            if (currentWindow != window) {
                window = currentWindow;
                windowCommands = 0;
            }
        }
    }

    private final Map<ModEvents.Event, List<Entry>> table = new EnumMap<>(ModEvents.Event.class);
    private final Map<String, Budget> budgets = new HashMap<>();
    private final Map<String, Long> cooldowns = new HashMap<>();
    private int depth;

    public EventDispatcher(List<ModRules> mods) {
        for (ModRules rules : mods) {
            for (ModEvents.Binding binding : rules.bindings()) {
                table.computeIfAbsent(binding.event(), key -> new ArrayList<>()).add(new Entry(rules, binding));
            }
        }
    }

    /** True when at least one binding listens for the event; the game's hooks use this to skip all other work. */
    public boolean handles(ModEvents.Event event) {
        return table.containsKey(event);
    }

    /**
     * Cheap test used before any work is done for an event: could some binding care about this subject? True when a
     * binding has no target, aims at a #tag (resolved only when the event fires), or names exactly this id. It never
     * allocates, so a busy event (a random tick, a mob's tick) costs nothing for subjects no rule mentions.
     */
    public boolean mayFire(ModEvents.Event event, String subjectId) {
        List<Entry> entries = table.get(event);
        if (entries == null) return false;
        for (Entry entry : entries) {
            String target = entry.binding().target();
            if (target == null || subjectId == null || target.startsWith("#") || target.equals(subjectId)) return true;
        }
        return false;
    }

    /** Forgets cooldowns and budgets (a new world has started, so tick counts start again). */
    public void reset() {
        cooldowns.clear();
        budgets.clear();
        depth = 0;
    }

    /**
     * Raises an event.
     *
     * @param subjectId the item, block or mob the event is about, as a full id (null for events with no target)
     * @param actorKey  something that tells actors apart (an entity's UUID text), used for cooldowns and tick spacing
     * @param tick      the server's tick count
     * @param x         the block position for {@code {x}} in commands (see the design: the block for block events and
     *                  item_use_on_block, otherwise the actor's block)
     */
    public void fire(ModEvents.Event event, String subjectId, String actorKey, long tick, int x, int y, int z, Env env, Sink sink) {
        List<Entry> entries = table.get(event);
        if (entries == null || depth >= MAX_DEPTH) return;
        depth++;
        try {
            for (Entry entry : entries) run(entry, subjectId, actorKey, tick, x, y, z, env, sink);
        } finally {
            depth--;
        }
    }

    private void run(Entry entry, String subjectId, String actorKey, long tick, int x, int y, int z, Env env, Sink sink) {
        ModEvents.Binding binding = entry.binding();
        if (binding.target() != null) {
            if (binding.targetIsTag()) {
                if (!env.subjectInTag(binding.target().substring(1))) return;
            } else if (!binding.target().equals(subjectId)) {
                return;
            }
        }
        if (binding.event().ticking() && Math.floorMod(tick + actorKey.hashCode(), (long) binding.interval()) != 0) return;
        if (!holds(binding.condition(), env)) return;
        if (binding.cooldown() > 0 && !startCooldown(entry, actorKey, tick)) return;

        ModRules rules = entry.rules();
        Budget budget = budgets.computeIfAbsent(rules.modId(), key -> new Budget());
        for (ModEvents.Action action : binding.actions()) {
            budget.roll(tick);
            if (budget.actions >= ACTIONS_PER_TICK) {
                warnOnce(budget, rules, sink, "ran too many actions at once");
                return;
            }
            budget.actions++;
            switch (action.kind()) {
                case COMMAND: {
                    if (!rules.commandsAllowed()) break;
                    String reason = CommandGuard.check(action.text());
                    if (reason != null) {
                        sink.warn("Mod " + rules.modId() + ": a command was refused (" + reason + ").");
                        break;
                    }
                    if (budget.commands >= COMMANDS_PER_TICK || budget.windowCommands >= COMMANDS_PER_SECOND) {
                        warnOnce(budget, rules, sink, "ran too many commands at once");
                        break;
                    }
                    budget.commands++;
                    budget.windowCommands++;
                    String text = fill(action.text(), env).replace("{x}", Integer.toString(x))
                        .replace("{y}", Integer.toString(y)).replace("{z}", Integer.toString(z));
                    sink.command(rules.modId(), text, CommandGuard.clampLevel(rules.commandLevel()));
                    break;
                }
                case EFFECT: sink.effect(action); break;
                case GIVE: sink.give(action); break;
                case MESSAGE: sink.message(filled(action, env)); break;
                case SOUND: sink.sound(action); break;
                case PARTICLE: sink.particle(action); break;
                case DAMAGE: sink.damage(action); break;
                case VELOCITY: sink.velocity(action); break;
                case DAMAGE_ITEM: sink.damageItem(action.amount()); break;
                case CONSUME_ITEM: sink.consumeItem(action.amount()); break;
                case HEAL: sink.heal(action); break;
                case FEED: sink.feed(action); break;
                case CLEAR_EFFECTS: sink.clearEffects(action); break;
                case IGNITE: sink.ignite(action); break;
                case XP: sink.xp(action.amount()); break;
                case TITLE: sink.title(filled(action, env)); break;
                case COOLDOWN: sink.cooldown(action.amount()); break;
                case SET_VALUE: sink.setValue(rules.modId(), action.id(), action.volume(), false); break;
                case ADD_VALUE: sink.setValue(rules.modId(), action.id(), action.volume(), true); break;
                case INTEROP: sink.interop(action.id(), fill(action.text(), env)); break;
                default: break;
            }
        }
    }

    /** Replaces {@code {value}} with the value the channel carried, when there is one. */
    static String fill(String text, Env env) {
        if (text == null || text.indexOf('{') < 0) return text;
        String value = env.channelValue();
        return value == null || value.isEmpty() ? text : text.replace("{value}", value);
    }

    /** The same action with {@code {value}} filled in its text and its id (the subtitle of a title). */
    static ModEvents.Action filled(ModEvents.Action action, Env env) {
        String text = fill(action.text(), env);
        String id = fill(action.id(), env);
        if ((text == null ? action.text() == null : text.equals(action.text()))
            && (id == null ? action.id() == null : id.equals(action.id()))) return action;
        return new ModEvents.Action(action.kind(), text, id, action.amount(), action.duration(), action.amplifier(),
            action.volume(), action.pitch(), action.flag(), action.to());
    }

    private void warnOnce(Budget budget, ModRules rules, Sink sink, String what) {
        if (budget.warned) return;
        budget.warned = true;
        sink.warn("Mod " + rules.modId() + " " + what + "; the extra ones are skipped.");
    }

    /** True (and starts the cooldown) when the binding is ready for this actor. */
    private boolean startCooldown(Entry entry, String actorKey, long tick) {
        String key = entry.rules().modId() + "#" + entry.binding().index() + "|" + actorKey;
        Long last = cooldowns.get(key);
        // A tick count that went backwards means the world restarted: treat the binding as ready.
        if (last != null && tick >= last && tick - last < entry.binding().cooldown()) return false;
        if (cooldowns.size() >= PRUNE_AT) prune(tick);
        cooldowns.put(key, tick);
        return true;
    }

    private void prune(long tick) {
        Set<String> stale = new HashSet<>();
        for (Map.Entry<String, Long> entry : cooldowns.entrySet()) {
            if (tick < entry.getValue() || tick - entry.getValue() > ModEvents.MAX_COOLDOWN) stale.add(entry.getKey());
        }
        cooldowns.keySet().removeAll(stale);
        if (cooldowns.size() >= PRUNE_AT) cooldowns.clear();
    }

    /** True when every condition that is set holds. */
    public static boolean holds(ModEvents.Condition condition, Env env) {
        if (condition == ModEvents.Condition.NONE) return true;
        if (condition.sneaking() != null && condition.sneaking() != env.sneaking()) return false;
        if (!condition.dimensions().isEmpty() && !condition.dimensions().contains(env.dimension())) return false;
        if (condition.time() != null && ("day".equals(condition.time()) != env.isDay())) return false;
        if (condition.weather() != null && !condition.weather().equals(env.weather())) return false;
        if (condition.yMin() != null && env.blockY() < condition.yMin()) return false;
        if (condition.yMax() != null && env.blockY() > condition.yMax()) return false;
        if (condition.healthBelow() >= 0 && !(env.healthFraction() < condition.healthBelow())) return false;
        if (condition.holding() != null && !env.holdingIs(condition.holding())) return false;
        if (!condition.biomes().isEmpty()) {
            boolean any = false;
            for (String biome : condition.biomes()) {
                if (env.biomeIs(biome)) {
                    any = true;
                    break;
                }
            }
            if (!any) return false;
        }
        ModEvents.Extra extra = condition.extra();
        if (extra != null) {
            if (extra.lightMax() != null && env.light() > extra.lightMax()) return false;
            if (extra.blockBelow() != null && !env.blockBelowIs(extra.blockBelow())) return false;
            if (extra.offhand() != null && extra.offhand() != !env.offhandEmpty()) return false;
            if (extra.inWater() != null && extra.inWater() != env.inWater()) return false;
            if (extra.onGround() != null && extra.onGround() != env.onGround()) return false;
            if (!extra.entityType().isEmpty()) {
                boolean any = false;
                for (String type : extra.entityType()) {
                    if (env.otherEntityIs(type)) {
                        any = true;
                        break;
                    }
                }
                if (!any) return false;
            }
            if (extra.hasEffect() != null && !env.hasEffect(extra.hasEffect())) return false;
            ModEvents.ValueTest test = extra.value();
            if (test != null) {
                if (test.isTrue() != null) {
                    double number = env.value(test.key());
                    boolean actual = number != 0.0 || !env.valueText(test.key()).isEmpty();
                    if (actual != test.isTrue()) return false;
                } else if (test.equalsText() != null) {
                    if (!test.equalsText().equals(env.valueText(test.key()))) return false;
                } else {
                    double number = env.value(test.key());
                    if (test.atLeast() != null && number < test.atLeast()) return false;
                    if (test.atMost() != null && number > test.atMost()) return false;
                }
            }
        }
        // The random roll goes last so a binding that fails a cheaper test does not spend a number.
        return condition.chance() >= 1.0 || env.random() < condition.chance();
    }

    /** The bindings that listen for an event, in load order (for tests and the details page). */
    public List<ModEvents.Binding> bindingsFor(ModEvents.Event event) {
        List<Entry> entries = table.get(event);
        if (entries == null) return List.of();
        List<ModEvents.Binding> out = new ArrayList<>();
        for (Entry entry : entries) out.add(entry.binding());
        return Collections.unmodifiableList(out);
    }
}

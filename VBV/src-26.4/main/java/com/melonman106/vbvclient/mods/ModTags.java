package com.melonman106.vbvclient.mods;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

/**
 * A mod's optional {@code tags.json}, and the index of every loaded mod's tags. Tags are groups of items, blocks or
 * entities that a mod can name instead of listing each id: {@code "#ruby_tools:gems"}.
 *
 * <pre>{@code
 * { "items":     { "gems": ["ruby", "ruby_shard", "minecraft:diamond"] },
 *   "blocks":    { "ores": ["ruby_ore"] },
 *   "entities":  { "undead": ["minecraft:zombie", "minecraft:skeleton"] } }
 * }</pre>
 *
 * <p>Tags are used everywhere the mod system matches a subject: an event's {@code target}, {@code if.holding}, a loot
 * pool's tool match, a spawn rule's {@code block_below} and the cross-mod tags other mods publish through
 * {@code interop.json}. They are <b>not</b> written into the game's own data-pack tags: recipes still use real item
 * tags, and a mod that needs one can ship {@code data/<mod>/tags/item/...} in its assets.</p>
 *
 * <p>No game classes are used here, so a plain-JVM test can read the file.</p>
 */
public final class ModTags {
    public static final int MAX_TAGS = 128;
    public static final int MAX_MEMBERS = 256;
    /** The namespace cross-mod tags are published under ({@code #vbvinterop:gems}). */
    public static final String INTEROP_NAMESPACE = "vbvinterop";

    public static final List<String> KINDS = List.of("items", "blocks", "entities");

    private static final Pattern LOCATION = Pattern.compile("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+");
    private static final Set<String> KNOWN = Set.of("items", "blocks", "entities");

    /** One tag: its full id ({@code ruby_tools:gems}) and its members ({@code ruby_tools:ruby}). */
    public record Tag(String id, List<String> members) {}

    /** Every tag a mod declares, by kind. */
    public static final class Declared {
        private final Map<String, Map<String, List<String>>> byKind = new LinkedHashMap<>();

        void add(String kind, String tag, List<String> members) {
            byKind.computeIfAbsent(kind, key -> new LinkedHashMap<>()).put(tag, members);
        }

        public Map<String, List<String>> of(String kind) {
            return byKind.getOrDefault(kind, Map.of());
        }

        public boolean isEmpty() {
            for (Map<String, List<String>> tags : byKind.values()) if (!tags.isEmpty()) return false;
            return true;
        }

        public int count() {
            int count = 0;
            for (Map<String, List<String>> tags : byKind.values()) count += tags.size();
            return count;
        }
    }

    public record Result(Declared tags, List<String> problems, List<String> warnings) {}

    private ModTags() {}

    public static Result parse(String modId, String json) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Declared declared = new Declared();
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                problems.add("tags.json must be a JSON object ({ ... }).");
                return new Result(declared, problems, warnings);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("tags.json is not valid JSON: " + firstLine(ex.getMessage()));
            return new Result(declared, problems, warnings);
        }
        for (String key : root.keySet()) {
            if (!KNOWN.contains(key)) warnings.add("tags.json: unknown field \"" + key + "\" is ignored (it must be one of " + String.join(", ", KINDS) + ").");
        }
        for (String kind : KINDS) {
            JsonElement element = root.get(kind);
            if (element == null || element.isJsonNull()) continue;
            if (!element.isJsonObject()) {
                problems.add("tags.json: \"" + kind + "\" must be an object of tag name to a list of ids.");
                continue;
            }
            JsonObject tags = element.getAsJsonObject();
            if (tags.size() > MAX_TAGS) {
                problems.add("tags.json lists " + tags.size() + " " + kind + " tags; the limit is " + MAX_TAGS + ".");
                continue;
            }
            for (Map.Entry<String, JsonElement> entry : tags.entrySet()) {
                String tag = entry.getKey().trim().toLowerCase(Locale.ROOT);
                if (!LOCATION.matcher(tag).matches()) {
                    problems.add("tags.json " + kind + " tag \"" + entry.getKey() + "\" must be 1-64 characters of lowercase letters, digits, _ . - /.");
                    continue;
                }
                String full = tag.contains(":") ? tag : modId + ":" + tag;
                if (full.startsWith("minecraft:")) {
                    problems.add("tags.json " + kind + " tag \"" + entry.getKey() + "\": a mod cannot change the game's own tags; use its own name instead.");
                    continue;
                }
                if (!entry.getValue().isJsonArray()) {
                    problems.add("tags.json tag \"" + tag + "\" must be a list of ids.");
                    continue;
                }
                JsonElement list = entry.getValue();
                if (list.getAsJsonArray().isEmpty() || list.getAsJsonArray().size() > MAX_MEMBERS) {
                    problems.add("tags.json tag \"" + tag + "\" must list 1-" + MAX_MEMBERS + " ids.");
                    continue;
                }
                List<String> members = new ArrayList<>();
                boolean bad = false;
                for (JsonElement member : list.getAsJsonArray()) {
                    String id = member.isJsonPrimitive() && member.getAsJsonPrimitive().isString() ? member.getAsString().trim().toLowerCase(Locale.ROOT) : null;
                    if (id == null || !LOCATION.matcher(id).matches()) {
                        problems.add("tags.json tag \"" + tag + "\": " + member + " is not an id such as ruby or minecraft:diamond.");
                        bad = true;
                        break;
                    }
                    members.add(id.contains(":") ? id : modId + ":" + id);
                }
                if (!bad) declared.add(kind, full, Collections.unmodifiableList(members));
            }
        }
        return new Result(declared, problems, warnings);
    }

    /** Reads a tag reference ({@code #minecraft:is_forest}) into {@code kind} + {@code minecraft:is_forest}. */
    public static String strip(String tagOrId) {
        return tagOrId.startsWith("#") ? tagOrId.substring(1) : tagOrId;
    }

    /**
     * Every loaded tag, merged. A tag contributed by several mods through {@code interop.json} keeps all its members.
     * The index is built once, after the mods are loaded, and never changes.
     */
    public static final class Index {
        private final Map<String, Map<String, Set<String>>> byKind = new HashMap<>();
        private final Map<String, Set<String>> contributors = new HashMap<>();

        private Index() {}

        /** Adds every tag of one mod; a local member id has the mod's namespace already. */
        void addAll(String modId, Declared declared) {
            for (String kind : KINDS) {
                for (Map.Entry<String, List<String>> entry : declared.of(kind).entrySet()) {
                    Set<String> members = byKind.computeIfAbsent(kind, key -> new HashMap<>())
                        .computeIfAbsent(entry.getKey(), key -> new TreeSet<>());
                    members.addAll(entry.getValue());
                    contributors.computeIfAbsent(kind + "|" + entry.getKey(), key -> new TreeSet<>()).add(modId);
                }
            }
        }

        /** Adds one member to a tag another mod (or this one) published, for {@code interop.json} contributions. */
        void addMember(String kind, String tag, String member) {
            byKind.computeIfAbsent(kind, key -> new HashMap<>()).computeIfAbsent(tag, key -> new TreeSet<>()).add(member);
        }

        /** True when {@code id} is in {@code tag}; {@code tag} has no leading #. */
        public boolean member(String kind, String tag, String id) {
            Map<String, Set<String>> tags = byKind.get(kind);
            if (tags == null) return false;
            Set<String> members = tags.get(tag);
            return members != null && members.contains(id);
        }

        /** The members of a tag, in order. */
        public Set<String> members(String kind, String tag) {
            Map<String, Set<String>> tags = byKind.get(kind);
            if (tags == null) return Set.of();
            return Collections.unmodifiableSet(tags.getOrDefault(tag, Set.of()));
        }

        /** Every tag of a kind, full id to members (for the details page and tests). */
        public Map<String, Set<String>> tags(String kind) {
            Map<String, Set<String>> tags = byKind.get(kind);
            return tags == null ? Map.of() : Collections.unmodifiableMap(tags);
        }

        public Set<String> contributors(String kind, String tag) {
            return contributors.getOrDefault(kind + "|" + tag, Set.of());
        }

        /**
         * Resolves an id or a tag reference to the ids it names. A plain id comes back unchanged; {@code #tag} becomes
         * every member, in order, with nested tags followed up to eight levels and duplicates and cycles dropped. This
         * is what a game-side hook needs when it wants the blocks or items behind a rule.
         */
        public List<String> expand(String kind, String reference) {
            List<String> out = new ArrayList<>();
            if (reference == null || reference.isEmpty()) return out;
            if (!reference.startsWith("#")) {
                out.add(reference);
                return Collections.unmodifiableList(out);
            }
            resolve(kind, strip(reference), out, new java.util.HashSet<String>(), 0);
            return Collections.unmodifiableList(out);
        }

        private void resolve(String kind, String tag, List<String> out, Set<String> visited, int depth) {
            if (depth > 8 || !visited.add(tag)) return;
            for (String member : members(kind, tag)) {
                if (member.startsWith("#")) resolve(kind, strip(member), out, visited, depth + 1);
                else if (!out.contains(member)) out.add(member);
            }
        }

        public int count() {
            int count = 0;
            for (Map<String, Set<String>> tags : byKind.values()) count += tags.size();
            return count;
        }
    }

    public static Index emptyIndex() {
        return new Index();
    }

    /** Builds the index of every loaded mod, in load order. */
    public static Index build(List<ModPackage> mods) {
        Index index = new Index();
        for (ModPackage pkg : mods) {
            if (pkg.tags != null) index.addAll(pkg.manifest.id, pkg.tags);
        }
        for (ModPackage pkg : mods) {
            if (pkg.interop == null) continue;
            for (ModInterop.Contribution contribution : pkg.interop.contributions()) {
                index.addMember(contribution.kind(), contribution.tag(), contribution.member());
            }
        }
        return index;
    }

    private static String firstLine(String message) {
        if (message == null) return "unreadable";
        int end = message.indexOf('\n');
        String line = end >= 0 ? message.substring(0, end) : message;
        return line.length() > 160 ? line.substring(0, 160) + "..." : line;
    }
}

package com.melonman106.vbvclient.shaderpack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * The id lists of a pack: {@code block.properties} ({@code block.10001 = minecraft:oak_leaves minecraft:slab:type=top}),
 * {@code item.properties} and {@code entity.properties}. An id is what the shader sees ({@code mc_Entity.x}, {@code
 * heldItemId}, {@code entityId}); the words after {@code =} are names, with optional {@code property=value} parts after
 * colons. A name with no namespace is in {@code minecraft}. Other keys of those files ({@code layer.*} and so on) are kept
 * by the properties object. No game classes.
 */
public final class IdMaps {
    /** One name of a list: {@code namespace:name} and the {@code property=value} filters, as written. */
    public record Entry(String namespace, String name, Map<String, String> properties) {
        public String id() {
            return namespace + ":" + name;
        }
    }

    private static final Pattern NAME = Pattern.compile("[a-z0-9_./-]+");

    private final Map<Integer, List<Entry>> byId = new LinkedHashMap<>();
    private final List<String> problems = new ArrayList<>();

    private IdMaps() {}

    /** Reads the keys {@code kind.N} ("block", "item" or "entity") of a parsed file. */
    public static IdMaps read(ShaderProperties properties, String kind) {
        IdMaps maps = new IdMaps();
        String prefix = kind + ".";
        for (Map.Entry<String, String> e : properties.withPrefix(prefix).entrySet()) {
            String key = e.getKey();
            int id;
            try {
                id = Integer.parseInt(key);
            } catch (NumberFormatException notAnId) {
                continue;
            }
            List<Entry> entries = new ArrayList<>();
            for (String token : ShaderProperties.words(e.getValue())) {
                Entry entry = parseToken(token);
                if (entry == null) maps.problems.add(prefix + key + ": cannot read \"" + token + "\"");
                else entries.add(entry);
            }
            maps.byId.put(id, entries);
        }
        return maps;
    }

    static Entry parseToken(String token) {
        String[] parts = token.split(":", -1);
        String namespace;
        String name;
        int firstProperty;
        if (parts.length >= 2 && !parts[1].contains("=")) {
            namespace = parts[0];
            int at = 1;
            // A few packs write ns::path by mistake: treat the empty part as no part.
            while (at < parts.length && parts[at].isEmpty()) at++;
            if (at >= parts.length) return null;
            name = parts[at];
            firstProperty = at + 1;
        } else {
            namespace = "minecraft";
            name = parts[0];
            firstProperty = 1;
        }
        if (!NAME.matcher(namespace).matches() || !NAME.matcher(name).matches()) return null;
        Map<String, String> properties = new LinkedHashMap<>();
        for (int i = firstProperty; i < parts.length; i++) {
            int eq = parts[i].indexOf('=');
            if (eq <= 0 || eq == parts[i].length() - 1) return null;
            properties.put(parts[i].substring(0, eq), parts[i].substring(eq + 1));
        }
        return new Entry(namespace, name, Collections.unmodifiableMap(properties));
    }

    public Map<Integer, List<Entry>> byId() {
        return Collections.unmodifiableMap(byId);
    }

    public int idCount() {
        return byId.size();
    }

    public int entryCount() {
        int n = 0;
        for (List<Entry> l : byId.values()) n += l.size();
        return n;
    }

    public List<String> problems() {
        return Collections.unmodifiableList(problems);
    }

    /** The ids whose list has this name, with no property filter or any (for the mesher, the first match decides). */
    public List<Integer> idsOf(String namespace, String name) {
        List<Integer> out = new ArrayList<>();
        for (Map.Entry<Integer, List<Entry>> e : byId.entrySet()) {
            for (Entry entry : e.getValue()) {
                if (entry.namespace().equals(namespace) && entry.name().equals(name)) {
                    out.add(e.getKey());
                    break;
                }
            }
        }
        return out;
    }
}

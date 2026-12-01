package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * The {@code vbvclient:mods} message a VBV client sends on joining: the game, the emulated Fabric Loader and Fabric
 * API, this client, and every imported mod that is loaded, turned on and allowed on this server.
 *
 * <p>The reader is strict on purpose: a message that is not in format 1, has an invalid id, repeats an id or names an
 * unknown kind is reported as broken and the caller should ignore the whole message. It never throws.</p>
 *
 * <p>Entries marked {@code emulated} are the client's fakes (Fabric Loader and Fabric API are not really installed);
 * they are kept in the list, as the client sends them, so a requirement can be checked against what the client
 * actually reports.</p>
 */
public final class ModsList {
    public static final int FORMAT = 1;
    /** More entries than any client can legitimately send; a longer list is rejected. */
    public static final int MAX_ENTRIES = 256;

    /** The same id rule the client's mod manifests use. */
    private static final Pattern ID = Pattern.compile("[a-z][a-z0-9_-]{1,63}");
    private static final Set<String> KINDS = Set.of("game", "loader", "api", "client", "mod");

    /** One line of the client's list. */
    public record Entry(String id, String version, String kind, boolean emulated, String backing) {}

    /** What a message says, and everything that keeps it from being used. */
    public record Result(String client, String clientVersion, String minecraft, List<Entry> entries,
                         boolean truncated, List<String> problems) {
        public boolean ok() {
            return problems.isEmpty();
        }

        /** id to version, for the requirement check. */
        public Map<String, String> versions() {
            Map<String, String> map = new LinkedHashMap<>();
            for (Entry entry : entries) map.put(entry.id(), entry.version());
            return map;
        }
    }

    private ModsList() {}

    public static Result parse(String json) {
        List<String> problems = new ArrayList<>();
        try {
            Map<String, Object> root = Json.asObject(Json.parse(json));
            if (root == null) return broken("The message is not a JSON object.");

            long format = Json.integer(root.get("format"), 0);
            if (format != FORMAT) problems.add("Uses format " + format + "; this mod reads format " + FORMAT + ".");

            String client = Json.trim(Json.text(root.get("client"), ""), 32);
            String clientVersion = Json.trim(Json.text(root.get("clientVersion"), ""), 40);
            String minecraft = Json.trim(Json.text(root.get("minecraft"), ""), 40);
            boolean truncated = Json.bool(root.get("truncated"), false);

            List<Object> raw = Json.asArray(root.get("mods"));
            if (raw == null) {
                problems.add("The message has no \"mods\" list.");
                return new Result(client, clientVersion, minecraft, List.of(), truncated, List.copyOf(problems));
            }
            if (raw.size() > MAX_ENTRIES) {
                problems.add("The message lists " + raw.size() + " mods; at most " + MAX_ENTRIES + " are accepted.");
            }

            List<Entry> entries = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            for (int i = 0; i < raw.size() && i < MAX_ENTRIES; i++) {
                Map<String, Object> object = Json.asObject(raw.get(i));
                String where = "mods[" + i + "]";
                if (object == null) {
                    problems.add(where + " is not an object.");
                    continue;
                }
                String id = Json.trim(Json.text(object.get("id"), ""), 64);
                if (!ID.matcher(id).matches()) {
                    problems.add(where + ": \"" + id + "\" is not a valid mod id.");
                    continue;
                }
                if (!seen.add(id)) {
                    problems.add(where + ": the id \"" + id + "\" appears twice.");
                    continue;
                }
                String version = Json.trim(Json.text(object.get("version"), ""), 40);
                if (version.isEmpty()) version = "*";
                String kind = Json.trim(Json.text(object.get("kind"), ""), 16);
                if (!KINDS.contains(kind)) {
                    problems.add(where + ": \"" + kind + "\" is not a known kind.");
                    continue;
                }
                boolean emulated = Json.bool(object.get("emulated"), false);
                String backing = Json.trim(Json.text(object.get("backing"), ""), 16);
                entries.add(new Entry(id, version, kind, emulated, backing));
            }
            return new Result(client, clientVersion, minecraft, List.copyOf(entries), truncated, List.copyOf(problems));
        } catch (RuntimeException ex) {
            problems.add("The message is not valid JSON: " + ex.getMessage());
            return new Result("", "", "", List.of(), false, List.copyOf(problems));
        }
    }

    private static Result broken(String problem) {
        return new Result("", "", "", List.of(), false, List.of(problem));
    }
}

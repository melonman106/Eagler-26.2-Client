package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The mod's configuration: the text the client's screen shows, whether players without the mods are refused, whether
 * clients that cannot run Fabric's registry sync are let in, and the mods themselves. Read from
 * {@code config/vbv-required-mods.json}; the file itself is handled by the plugin, so this class stays free of game and
 * Fabric classes.
 */
public final class Config {
    public static final String FILE_NAME = "vbv-required-mods.json";
    public static final String DEFAULT_MESSAGE = "This server needs client mods. Install them, then join again.";

    public final String message;
    public final boolean enforce;
    public final boolean allowClientsWithoutRegistrySync;
    public final int modsListTimeoutSeconds;
    public final List<Requirement> mods;
    public final List<String> problems;

    private Config(String message, boolean enforce, boolean allowClientsWithoutRegistrySync, int modsListTimeoutSeconds,
                   List<Requirement> mods, List<String> problems) {
        this.message = message;
        this.enforce = enforce;
        this.allowClientsWithoutRegistrySync = allowClientsWithoutRegistrySync;
        this.modsListTimeoutSeconds = modsListTimeoutSeconds;
        this.mods = mods;
        this.problems = problems;
    }

    /** The file written when there is none yet: nothing is required until it is filled in. */
    public static String defaults() {
        return """
            {
              "message": "%s",
              "enforce": false,
              "allowClientsWithoutRegistrySync": true,
              "modsListTimeoutSeconds": 5,
              "mods": []
            }
            """.formatted(DEFAULT_MESSAGE);
    }

    public static Config parse(String json) {
        List<String> problems = new ArrayList<>();
        try {
            Map<String, Object> root = Json.asObject(Json.parse(json));
            if (root == null) return empty(List.of("The config is not a JSON object."));

            String message = Json.trim(Json.text(root.get("message"), ""), RequiredModsMessage.MAX_MESSAGE);
            if (message.isEmpty()) message = DEFAULT_MESSAGE;

            boolean enforce = Json.bool(root.get("enforce"), false);
            boolean allowSync = Json.bool(root.get("allowClientsWithoutRegistrySync"), true);
            int timeout = (int) Math.max(1L, Math.min(300L, Json.integer(root.get("modsListTimeoutSeconds"), 5L)));

            List<Object> raw = Json.asArray(root.get("mods"));
            if (raw == null) {
                problems.add("The config has no \"mods\" list; nothing will be required.");
                return new Config(message, enforce, allowSync, timeout, List.of(), List.copyOf(problems));
            }

            List<Requirement> mods = new ArrayList<>();
            for (int i = 0; i < raw.size(); i++) {
                String where = "mods[" + i + "]";
                Requirement.Parsed parsed = Requirement.parse(raw.get(i), where);
                problems.addAll(parsed.problems());
                if (parsed.requirement() != null && parsed.problems().isEmpty()) mods.add(parsed.requirement());
            }
            problems.addAll(Requirement.validate(mods));
            return new Config(message, enforce, allowSync, timeout, List.copyOf(mods), List.copyOf(problems));
        } catch (RuntimeException ex) {
            return empty(List.of("The config is not valid JSON: " + ex.getMessage()));
        }
    }

    private static Config empty(List<String> problems) {
        return new Config(DEFAULT_MESSAGE, false, true, 5, List.of(), List.copyOf(problems));
    }
}

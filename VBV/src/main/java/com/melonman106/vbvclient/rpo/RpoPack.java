package com.melonman106.vbvclient.rpo;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One pack with Respackopts: its option definition, its {@code .rpo} rules and its presets, read from text the caller
 * fetched from the pack. Nothing here touches the game or any storage.
 */
public final class RpoPack {
    public static final int MAX_PRESETS = 32;

    private final RpoConfig config;
    private final RpoRules rules;
    private final Map<String, JsonObject> presets;
    private final List<String> problems;

    private RpoPack(RpoConfig config, RpoRules rules, Map<String, JsonObject> presets, List<String> problems) {
        this.config = config;
        this.rules = rules;
        this.presets = presets;
        this.problems = problems;
    }

    public RpoConfig config() { return config; }

    public RpoRules rules() { return rules; }

    /** Preset names (the file names without {@code .json5}) mapped to their values, in name order. */
    public Map<String, JsonObject> presets() { return presets; }

    /** Everything that was skipped or unsupported while reading, in plain words. */
    public List<String> problems() { return problems; }

    public String id() { return config.id(); }

    /** False for formats older than {@link RpoConfig#MIN_FORMAT}: such a pack is used as it is, without options. */
    public boolean supported() { return config.version() >= RpoConfig.MIN_FORMAT; }

    /**
     * @param rootText   the text of {@code respackopts.json5}
     * @param rpoFiles   paths of the {@code .rpo} files mapped to their text
     * @param presetFiles preset names mapped to the text of their {@code .json5} file
     * @throws Json5.ParseException when the root file is not a usable description (no id or format version, or broken JSON5)
     */
    public static RpoPack parse(String rootText, Map<String, String> rpoFiles, Map<String, String> presetFiles) throws Json5.ParseException {
        JsonElement root = Json5.parse(rootText);
        if (!root.isJsonObject()) throw new Json5.ParseException("expected an object", 1);
        RpoConfig config = RpoConfig.parse(root.getAsJsonObject());
        List<String> problems = new ArrayList<>(config.problems());
        if (config.version() < RpoConfig.MIN_FORMAT) {
            problems.add("format version " + config.version() + " is older than " + RpoConfig.MIN_FORMAT + " and is not supported: the pack is used without options");
        }
        RpoRules rules = RpoRules.parse(rpoFiles);
        problems.addAll(rules.problems());

        Map<String, JsonObject> presets = new LinkedHashMap<>();
        List<String> names = new ArrayList<>(presetFiles.keySet());
        Collections.sort(names);
        for (String name : names) {
            if (presets.size() >= MAX_PRESETS) {
                problems.add("more than " + MAX_PRESETS + " presets: the rest are ignored");
                break;
            }
            try {
                JsonElement preset = Json5.parse(presetFiles.get(name));
                if (preset.isJsonObject()) presets.put(name, preset.getAsJsonObject());
                else problems.add("preset " + name + ": expected an object");
            } catch (Json5.ParseException e) {
                problems.add("preset " + name + ": " + e.getMessage());
            }
        }
        return new RpoPack(config, rules, Collections.unmodifiableMap(presets), Collections.unmodifiableList(problems));
    }
}

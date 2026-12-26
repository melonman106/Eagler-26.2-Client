package com.melonman106.vbvclient.mods;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Lua-mod half of a Zeus mod (the mod type of Eagler Litematica): the metadata fields that are not part of an
 * ordinary manifest, and the checks that need the whole zip.
 *
 * <p>A Lua mod keeps the shape of every other imported mod ({@link ModPackage}, {@link ModStore}, folder sync, server
 * rules, details pane), but its files are Lua scripts instead of JSON content lists. This class reads
 * {@code metadata.json} and checks that the main script is there, that every literal {@code require("...")} names a
 * file in the zip, and which optional texture pack rides along in {@code pack/}.</p>
 *
 * <p>No game classes are used here, so this runs on a plain JVM. A Lua VM is not part of this client version: the
 * scripts are kept and listed, and {@link #NOT_RUN} says why they do nothing yet.</p>
 */
public final class ModLua {
    /** The Zeus mod API version this client reads the metadata of. */
    public static final int SUPPORTED_API = 1;
    /** Shown wherever a Lua mod is not run: the type is accepted and kept, but this client has no Lua VM yet. */
    public static final String NOT_RUN = "Lua mods are imported and kept, but their scripts do not run in this client version yet.";

    /** {@code require("lib.foo")} or {@code require 'lib.foo'}: only literal names are checked. */
    private static final Pattern REQUIRE = Pattern.compile("\\brequire\\s*\\(?\\s*[\"']([A-Za-z0-9_./-]+)[\"']");
    private static final Pattern MAIN_PATH = Pattern.compile("[A-Za-z0-9_./-]+");
    private static final Pattern VERSION_CHARS = Pattern.compile("[0-9a-z.*?_+-]+", Pattern.CASE_INSENSITIVE);

    /** The Zeus mod API version from metadata.json (1 when the file does not say). */
    public final int api;
    /** The main script path inside the zip ("main.lua" unless metadata.json names another one). */
    public final String main;
    /** Minecraft version patterns from metadata.json, such as ["26.*"]; empty when the mod does not say. */
    public final List<String> minecraft;
    /** The licence text from metadata.json, or "" when it does not say. */
    public final String license;
    /** Kept Lua script paths, the main script first and the rest in zip order. */
    public final List<String> scripts;
    /** Size of all kept Lua scripts together, in bytes. */
    public final int scriptBytes;
    /** Bundled texture packs found in {@code pack/}, such as "pack/Texture-Pack.zip". */
    public final List<String> packs;
    /** Size of all bundled packs together, in bytes. */
    public final long packBytes;
    /** Zip files that are not part of the mod (docs, pictures) and were left out. */
    public final int ignoredFiles;

    private ModLua(int api, String main, List<String> minecraft, String license, List<String> scripts, int scriptBytes,
                   List<String> packs, long packBytes, int ignoredFiles) {
        this.api = api;
        this.main = main;
        this.minecraft = Collections.unmodifiableList(minecraft);
        this.license = license;
        this.scripts = Collections.unmodifiableList(scripts);
        this.scriptBytes = scriptBytes;
        this.packs = Collections.unmodifiableList(packs);
        this.packBytes = packBytes;
        this.ignoredFiles = ignoredFiles;
    }

    /** A Lua mod's details when {@code problems} is empty. */
    public record Result(ModLua lua, List<String> problems, List<String> warnings) {
        public boolean ok() {
            return lua != null && problems.isEmpty();
        }
    }

    /**
     * Reads the Lua-only fields of {@code metadata.json} and checks the Lua files of the zip.
     *
     * @param metadataJson the text of metadata.json (its common fields, such as id and name, are read by {@link ModManifest})
     * @param files        the kept files of the zip, by cleaned path
     * @param ignoredFiles how many zip files were left out because they are not part of a Lua mod
     */
    public static Result read(String metadataJson, Map<String, byte[]> files, int ignoredFiles) {
        List<String> problems = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        JsonObject root;
        try {
            JsonElement parsed = JsonParser.parseString(metadataJson);
            if (!parsed.isJsonObject()) {
                problems.add("metadata.json must be a JSON object ({ ... }).");
                return new Result(null, problems, warnings);
            }
            root = parsed.getAsJsonObject();
        } catch (JsonParseException | IllegalStateException ex) {
            problems.add("metadata.json is not valid JSON.");
            return new Result(null, problems, warnings);
        }

        int api = 1;
        if (root.has("api")) {
            Integer value = integer(root.get("api"));
            if (value == null) {
                problems.add("metadata.json: \"api\" must be a whole number (the Zeus mod API version, 1).");
            } else if (value < 1) {
                problems.add("metadata.json: \"api\" must be at least 1.");
            } else if (value > SUPPORTED_API) {
                problems.add("metadata.json: this mod asks for Zeus mod API " + value + ", but this client understands API "
                    + SUPPORTED_API + ".");
            } else {
                api = value;
            }
        }

        String main = "main.lua";
        if (root.has("main")) {
            JsonElement element = root.get("main");
            if (element.isJsonPrimitive() && element.getAsJsonPrimitive().isString()) main = element.getAsString().trim();
            else problems.add("metadata.json: \"main\" must be text, such as \"main.lua\".");
        }
        if (!MAIN_PATH.matcher(main).matches() || !main.endsWith(".lua") || main.contains("..") || main.startsWith("/")) {
            problems.add("metadata.json: \"main\" must be a relative .lua path inside the zip, such as \"main.lua\".");
        } else {
            byte[] bytes = files.get(main);
            if (bytes == null) {
                problems.add("metadata.json: the main script \"" + main + "\" is missing from the zip.");
            } else if (new String(bytes, StandardCharsets.UTF_8).trim().isEmpty()) {
                problems.add("The main script \"" + main + "\" is empty.");
            }
        }

        List<String> minecraft = new ArrayList<>();
        JsonElement mc = root.get("minecraft");
        if (mc != null && !mc.isJsonNull()) {
            List<JsonElement> patterns = new ArrayList<>();
            if (mc.isJsonArray()) mc.getAsJsonArray().forEach(patterns::add);
            else patterns.add(mc);
            for (JsonElement element : patterns) {
                if (!element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) {
                    problems.add("metadata.json: \"minecraft\" must be a list of version patterns such as [\"26.*\"].");
                    continue;
                }
                String pattern = element.getAsString().trim();
                if (pattern.isEmpty() || pattern.length() > 32 || !VERSION_CHARS.matcher(pattern).matches()) {
                    problems.add("metadata.json: \"minecraft\" entries must be short version patterns such as \"26.*\".");
                    continue;
                }
                minecraft.add(pattern);
            }
        }
        if (!minecraft.isEmpty()) {
            boolean matches = false;
            for (String pattern : minecraft) {
                if (matchesVersion(pattern, FabricFaker.MINECRAFT_VERSION)) matches = true;
            }
            if (!matches) {
                warnings.add("metadata.json: this mod asks for Minecraft " + String.join(", ", minecraft)
                    + ", but this client reports " + FabricFaker.MINECRAFT_VERSION + ". It may need a different game version.");
            }
        }

        String license = "";
        if (root.has("license") && root.get("license").isJsonPrimitive()) license = root.get("license").getAsString().trim();
        if (license.length() > 64) license = license.substring(0, 64);

        List<String> scripts = new ArrayList<>();
        int scriptBytes = 0;
        List<String> packs = new ArrayList<>();
        long packBytes = 0;
        for (Map.Entry<String, byte[]> entry : files.entrySet()) {
            String path = entry.getKey();
            if (path.endsWith(".lua")) {
                scripts.add(path);
                scriptBytes += entry.getValue().length;
            } else if (path.startsWith("pack/") && path.endsWith(".zip")) {
                packs.add(path);
                packBytes += entry.getValue().length;
            }
        }
        if (scripts.remove(main)) scripts.add(0, main);

        // A literal require() of a file that is not in the zip fails at start-up when the script runs. It is only a
        // warning here, so one optional module never stops the mod from being stored.
        Set<String> reported = new LinkedHashSet<>();
        for (String path : scripts) {
            String source = new String(files.get(path), StandardCharsets.UTF_8);
            Matcher matcher = REQUIRE.matcher(source);
            while (matcher.find()) {
                String target = matcher.group(1);
                if (resolves(target, files)) continue;
                String missing = target.endsWith(".lua") ? target : target.replace('.', '/') + ".lua";
                String line = path + " requires \"" + target + "\", but " + missing + " is not in the zip.";
                if (reported.add(line)) warnings.add(line);
            }
        }
        if (!problems.isEmpty()) return new Result(null, problems, warnings);
        return new Result(new ModLua(api, main, minecraft, license, scripts, scriptBytes, packs, packBytes, ignoredFiles),
            problems, warnings);
    }

    /** True when a literal require() target names a file in the zip (dots become folder slashes, as Lua does). */
    private static boolean resolves(String target, Map<String, byte[]> files) {
        if (files.containsKey(target) || files.containsKey(target + ".lua")) return true;
        String path = target.replace('.', '/');
        return files.containsKey(path) || files.containsKey(path + ".lua");
    }

    /**
     * Matches a Minecraft version pattern the way mods write them: {@code *} is any run, {@code ?} one character and
     * {@code x} one number with optional parts, so {@code 26.*} and {@code 26.x} both match 26.2, 26.4 and 26.4.1.
     */
    static boolean matchesVersion(String pattern, String version) {
        if (pattern == null || version == null) return false;
        StringBuilder regex = new StringBuilder();
        for (char c : pattern.toLowerCase(Locale.ROOT).toCharArray()) {
            if (c == '*') regex.append(".*");
            else if (c == '?') regex.append('.');
            else if (c == 'x') regex.append("\\d+(?:\\.\\d+)*");
            else regex.append(Pattern.quote(String.valueOf(c)));
        }
        try {
            return version.toLowerCase(Locale.ROOT).matches(regex.toString());
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static Integer integer(JsonElement element) {
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return null;
        double value = element.getAsDouble();
        return value == Math.rint(value) && Math.abs(value) < 1e9 ? (int) value : null;
    }
}

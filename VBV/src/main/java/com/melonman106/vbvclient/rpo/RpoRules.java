package com.melonman106.vbvclient.rpo;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The {@code .rpo} files of a pack: small JSON5 files next to the file (or, as a file named {@code .rpo}, inside the
 * folder) they control. A rule can have
 * <ul>
 * <li>{@code condition}: a script that must be true for the file to be used;</li>
 * <li>{@code fallback} or {@code fallbacks} (a text or a list of texts): files to use instead while the condition is
 * false. Each candidate is used if it has no rule of its own or its own condition is true, so "pick one of three" works
 * the way the Respackopts docs describe. For a folder the single fallback is another folder that takes its place;</li>
 * <li>{@code expansions}: names mapped to scripts, whose results replace {@code ${name}} in the file's text.</li>
 * </ul>
 * Without a fallback a file whose condition is false is left out, as if the pack did not contain it.
 *
 * <p>All paths are pack paths with "/" ({@code assets/minecraft/textures/block/stone.png}). A condition that cannot be
 * read or evaluated counts as true (the pack's own file is kept) and is reported through {@link Bound#problems()}.
 * Plain Java, no game classes.</p>
 */
public final class RpoRules {
    static final int MAX_RULES = 20_000;
    static final int MAX_FALLBACKS = 32;
    static final int MAX_EXPANSIONS = 64;

    private static final class Rule {
        final String path;
        RpoScript condition;
        final List<String> fallbacks = new ArrayList<>();
        final Map<String, RpoScript> expansions = new LinkedHashMap<>();

        Rule(String path) {
            this.path = path;
        }
    }

    private final Map<String, Rule> files = new HashMap<>();
    private final Map<String, Rule> folders = new HashMap<>();
    private final List<String> problems = new ArrayList<>();

    private RpoRules() {}

    public boolean isEmpty() {
        return files.isEmpty() && folders.isEmpty();
    }

    public int count() {
        return files.size() + folders.size();
    }

    /** Problems found while reading the rule files. */
    public List<String> problems() {
        return Collections.unmodifiableList(problems);
    }

    /**
     * Reads rule files. Keys are the paths of the {@code .rpo} files ({@code assets/minecraft/x/y.png.rpo} controls
     * {@code assets/minecraft/x/y.png}; {@code assets/minecraft/x/.rpo} controls the folder {@code assets/minecraft/x}),
     * values their text.
     */
    public static RpoRules parse(Map<String, String> rpoFiles) {
        RpoRules rules = new RpoRules();
        for (Map.Entry<String, String> file : rpoFiles.entrySet()) {
            if (rules.count() >= MAX_RULES) {
                rules.problems.add("more than " + MAX_RULES + " .rpo files: the rest are ignored");
                break;
            }
            rules.read(file.getKey(), file.getValue());
        }
        return rules;
    }

    private void read(String rpoPath, String text) {
        boolean folder = rpoPath.equals(".rpo") || rpoPath.endsWith("/.rpo");
        String target = folder ? (rpoPath.length() <= 4 ? "" : rpoPath.substring(0, rpoPath.length() - 5)) : rpoPath.substring(0, rpoPath.length() - 4);
        Rule rule = new Rule(target);
        JsonElement root;
        try {
            root = Json5.parse(text);
        } catch (Json5.ParseException e) {
            problems.add(rpoPath + ": " + e.getMessage());
            return;
        }
        if (!root.isJsonObject()) {
            problems.add(rpoPath + ": expected an object");
            return;
        }
        JsonObject object = root.getAsJsonObject();

        JsonElement condition = object.get("condition");
        if (condition != null) {
            if (condition.isJsonPrimitive() && condition.getAsJsonPrimitive().isString()) {
                try {
                    rule.condition = RpoScript.compile(condition.getAsString());
                } catch (RpoScript.ScriptException e) {
                    problems.add(rpoPath + ": condition '" + shorten(condition.getAsString()) + "' is not supported (" + e.getMessage() + "); the file is kept");
                }
            } else {
                problems.add(rpoPath + ": the condition must be a text (the old JSON condition format is not supported); the file is kept");
            }
        }
        addFallbacks(rule, object.get("fallback"), rpoPath);
        addFallbacks(rule, object.get("fallbacks"), rpoPath);

        JsonElement expansions = object.get("expansions");
        if (expansions != null) {
            if (!expansions.isJsonObject() || folder) {
                problems.add(rpoPath + (folder ? ": expansions only work on files" : ": \"expansions\" must be an object"));
            } else {
                for (Map.Entry<String, JsonElement> e : expansions.getAsJsonObject().entrySet()) {
                    if (rule.expansions.size() >= MAX_EXPANSIONS) break;
                    JsonElement script = e.getValue();
                    if (!script.isJsonPrimitive()) {
                        problems.add(rpoPath + ": expansion '" + e.getKey() + "' must be a script text");
                        continue;
                    }
                    try {
                        rule.expansions.put(e.getKey(), RpoScript.compile(script.getAsString()));
                    } catch (RpoScript.ScriptException ex) {
                        problems.add(rpoPath + ": expansion '" + e.getKey() + "' is not supported (" + ex.getMessage() + ")");
                    }
                }
            }
        }
        if (rule.condition == null && rule.expansions.isEmpty()) return;
        (folder ? folders : files).put(target, rule);
    }

    private void addFallbacks(Rule rule, JsonElement element, String rpoPath) {
        if (element == null) return;
        List<JsonElement> list = new ArrayList<>();
        if (element.isJsonArray()) for (JsonElement e : (JsonArray) element) list.add(e);
        else list.add(element);
        for (JsonElement e : list) {
            if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
                problems.add(rpoPath + ": a fallback must be a path");
                continue;
            }
            String path = normalise(e.getAsString());
            if (!path.isEmpty() && rule.fallbacks.size() < MAX_FALLBACKS && !rule.fallbacks.contains(path)) rule.fallbacks.add(path);
        }
    }

    static String normalise(String path) {
        String p = path.trim().replace('\\', '/');
        while (p.startsWith("/")) p = p.substring(1);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    private static String shorten(String text) {
        return text.length() <= 60 ? text : text.substring(0, 57) + "...";
    }

    // ---- using the rules ----

    /** Answers for one set of option values. Remembers condition results, which cannot change until the pack is reloaded. */
    public Bound bind(RpoScript.Env env) {
        return new Bound(env);
    }

    /** What to do with a path: use these bytes ({@link #path()}, which can be another file), or leave it out. */
    public static final class Resolution {
        private final boolean hidden;
        private final String path;

        Resolution(boolean hidden, String path) {
            this.hidden = hidden;
            this.path = path;
        }

        public boolean hidden() { return hidden; }

        /** The pack path whose bytes serve the request; the same path unless a fallback took over. */
        public String path() { return path; }
    }

    public final class Bound {
        private final RpoScript.Env env;
        private final Map<Rule, Boolean> results = new HashMap<>();
        private final List<String> runtimeProblems = Collections.synchronizedList(new ArrayList<>());

        Bound(RpoScript.Env env) {
            this.env = env;
        }

        /** Problems met while evaluating (an unknown option name in a condition, say). */
        public List<String> problems() {
            synchronized (runtimeProblems) {
                return new ArrayList<>(runtimeProblems);
            }
        }

        private boolean holds(Rule rule) {
            if (rule.condition == null) return true;
            synchronized (results) {
                Boolean known = results.get(rule);
                if (known != null) return known;
                boolean value;
                try {
                    value = rule.condition.evalBoolean(env);
                } catch (RpoScript.ScriptException e) {
                    value = true;
                    runtimeProblems.add(rule.path + ": " + e.getMessage() + "; the file is kept");
                }
                results.put(rule, value);
                return value;
            }
        }

        public boolean isEmpty() {
            return RpoRules.this.isEmpty();
        }

        public Resolution resolve(String path) {
            if (isEmpty()) return new Resolution(false, path);
            String served = path;
            int slash = -1;
            // Folders from the outermost in: the first one whose condition is false decides.
            if (!folders.isEmpty()) {
                Rule root = folders.get("");
                if (root != null && !holds(root)) return fromFolder(root, "", path);
                while ((slash = path.indexOf('/', slash + 1)) > 0) {
                    String folder = path.substring(0, slash);
                    Rule rule = folders.get(folder);
                    if (rule != null && !holds(rule)) return fromFolder(rule, folder, path);
                }
            }
            Rule rule = files.get(path);
            if (rule == null || holds(rule)) return new Resolution(false, served);
            for (String candidate : rule.fallbacks) {
                Rule own = files.get(candidate);
                if (own == null || holds(own)) return new Resolution(false, candidate);
            }
            return new Resolution(true, path);
        }

        private Resolution fromFolder(Rule rule, String folder, String path) {
            if (rule.fallbacks.isEmpty()) return new Resolution(true, path);
            String replacement = rule.fallbacks.get(0);
            return new Resolution(false, replacement + path.substring(folder.length()));
        }

        /** True when the file has expansions, so its text has to go through {@link #expand}. */
        public boolean expands(String path) {
            Rule rule = files.get(path);
            return rule != null && !rule.expansions.isEmpty();
        }

        /** Replaces {@code ${name}} in the text of a file with the results of its expansions. Unknown names stay as written. */
        public String expand(String path, String text) {
            Rule rule = files.get(path);
            if (rule == null || rule.expansions.isEmpty() || text.indexOf("${") < 0) return text;
            String out = text;
            for (Map.Entry<String, RpoScript> e : rule.expansions.entrySet()) {
                String token = "${" + e.getKey() + "}";
                if (out.indexOf(token) < 0) continue;
                try {
                    out = out.replace(token, e.getValue().evalString(env));
                } catch (RpoScript.ScriptException ex) {
                    runtimeProblems.add(path + ": expansion '" + e.getKey() + "': " + ex.getMessage());
                }
            }
            return out;
        }
    }
}

package com.melonman106.vbvclient.shaderpack;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A pack's text for the option screens ({@code lang/en_US.lang}): {@code option.NAME}, {@code option.NAME.comment},
 * {@code value.NAME.VALUE}, {@code prefix.NAME}, {@code suffix.NAME}, {@code screen.NAME}, {@code screen.NAME.comment},
 * {@code profile.NAME}, {@code profile.NAME.comment}. A line is {@code key=value}; lines starting with {@code #} are
 * comments. Without a name here the screens write the option's name as it is. No game classes.
 */
public final class ShaderLang {
    private final Map<String, String> entries;

    private ShaderLang(Map<String, String> entries) {
        this.entries = entries;
    }

    public static ShaderLang empty() {
        return new ShaderLang(Collections.emptyMap());
    }

    public static ShaderLang parse(String text) {
        Map<String, String> entries = new LinkedHashMap<>();
        if (text != null) {
            if (text.startsWith("﻿")) text = text.substring(1);
            for (String raw : text.split("\n", -1)) {
                String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
                String trimmed = line.trim();
                if (trimmed.isEmpty() || trimmed.startsWith("#") || trimmed.startsWith("!")) continue;
                int eq = line.indexOf('=');
                if (eq <= 0) continue;
                String key = line.substring(0, eq).trim();
                if (key.isEmpty()) continue;
                entries.put(key, line.substring(eq + 1).trim());
            }
        }
        return new ShaderLang(entries);
    }

    /** Looks for lang/en_US.lang, then lang/en_us.lang. */
    public static ShaderLang load(PackSource files) {
        String text = files.text("lang/en_US.lang");
        if (text == null) text = files.text("lang/en_us.lang");
        return parse(text);
    }

    public int size() {
        return entries.size();
    }

    public String get(String key) {
        return entries.get(key);
    }

    public String option(String name) {
        return entries.get("option." + name);
    }

    public String optionComment(String name) {
        return entries.get("option." + name + ".comment");
    }

    public String value(String option, String value) {
        return entries.get("value." + option + "." + value);
    }

    public String screen(String name) {
        return entries.get("screen." + name);
    }

    public String profile(String name) {
        return entries.get("profile." + name);
    }
}

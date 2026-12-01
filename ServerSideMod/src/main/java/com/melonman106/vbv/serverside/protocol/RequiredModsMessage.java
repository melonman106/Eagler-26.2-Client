package com.melonman106.vbv.serverside.protocol;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Builds the {@code vbvclient:required_mods} message: format 1, one optional line of text for the screen and the list
 * of mods the client should install. The field names are the ones the client's reader looks for.
 */
public final class RequiredModsMessage {
    public static final int FORMAT = 1;
    /** The client cuts the message's own text to this many characters. */
    public static final int MAX_MESSAGE = 240;

    private RequiredModsMessage() {}

    public static String build(String message, List<Requirement> mods) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", FORMAT);
        String text = Json.trim(message, MAX_MESSAGE);
        if (!text.isEmpty()) root.put("message", text);

        List<Object> list = new ArrayList<>();
        for (Requirement requirement : mods) {
            Map<String, Object> object = new LinkedHashMap<>();
            object.put("id", requirement.id());
            object.put("name", requirement.name());
            object.put("version", requirement.version());
            object.put("url", requirement.url());
            object.put("sha256", requirement.sha256());
            object.put("size", requirement.size());
            list.add(object);
        }
        root.put("mods", list);
        return Json.write(root);
    }
}

package com.melonman106.vbvclient;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.melonman106.vbvclient.mods.ModPlatform;
import com.melonman106.vbvclient.mods.ModStore;
import org.teavm.jso.JSBody;

/**
 * Writes the installed imported mods to the browser so the next pre-game launcher visit can list
 * them beside the built-in switches.
 *
 * <p>The launcher runs before Java, so it cannot ask the mod store. It reads this small cache
 * instead. The cache carries the ids, display names and mod types (VBV mod or Lua mod); the launcher
 * keeps the on/off choice in its own instance record. It is refreshed at every client start, so an
 * import or removal appears on the next launcher visit.</p>
 */
public final class VBVLauncherMods {
    private static boolean published;

    private VBVLauncherMods() {}

    /** Writes the cache once the store is ready; safe to call again, and it retries until then. */
    public static void publish() {
        if (published) return;
        ModStore store = ModPlatform.store();
        if (store == null) return;
        try {
            JsonArray list = new JsonArray();
            for (ModStore.Installed mod : store.installed()) {
                JsonObject entry = new JsonObject();
                entry.addProperty("id", mod.id());
                entry.addProperty("name", mod.pkg() != null ? mod.pkg().manifest.name : mod.id());
                entry.addProperty("enabled", mod.enabled());
                entry.addProperty("type", mod.pkg() != null && mod.pkg().type() != null ? mod.pkg().type().label : "");
                list.add(entry);
            }
            setCacheJS(list.toString());
            published = true;
        } catch (Throwable t) {
            System.err.println("[VBV Launcher] the imported mod list could not be published: " + t);
        }
    }

    /** Rewrites the cache after an imported switch, so the next launcher visit sees the new state. */
    public static void refresh() {
        published = false;
        publish();
    }

    @JSBody(params = {"json"}, script = "try { localStorage.setItem('vbv.launcher.mods.v1', String(json)); } catch (e) { }")
    private static native void setCacheJS(String json);
}

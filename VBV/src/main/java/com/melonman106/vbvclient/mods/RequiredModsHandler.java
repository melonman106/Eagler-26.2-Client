package com.melonman106.vbvclient.mods;

import com.melonman106.vbvclient.VBVNav;
import com.melonman106.vbvclient.VBVRequiredModsScreen;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;

/**
 * Handles the server's {@code vbvclient:required_mods} message: checks it against the mods this game would report,
 * and opens {@link VBVRequiredModsScreen} when something is missing.
 *
 * <p>The screen is only shown when the server actually asks for something this client does not have. It is not
 * shown again for the same message within a minute, so a server that repeats the message cannot reopen it
 * constantly. Nothing is downloaded until the player presses the button on the screen.</p>
 */
public final class RequiredModsHandler {
    private static final long PROMPT_AGAIN_MS = 60_000L;
    private static String lastPrompt = "";
    private static long lastPromptAt;

    private RequiredModsHandler() {}

    /** Called from {@code ClientCommonPacketListenerImpl.handleCustomPayload} (see {@code patch_mods_net_hooks.py}). */
    public static void receive(RequiredModsPayload payload) {
        if (payload != null) receive(payload.json());
    }

    private static void receive(String json) {
        try {
            RequiredMods.Result required = RequiredMods.parse(json);
            if (!required.problems().isEmpty()) {
                System.err.println("[VBV mods] the server's required mods message was ignored: " + String.join(" ", required.problems()));
                return;
            }
            if (ModBootstrap.sessionSafeReason() != null) {
                System.err.println("[VBV mods] the server asks for mods, but this session was started without mods.");
                return;
            }
            List<RequiredMods.Check> checks = check(required);
            if (RequiredMods.satisfied(checks)) return;

            long now = System.currentTimeMillis();
            if (json.equals(lastPrompt) && now - lastPromptAt < PROMPT_AGAIN_MS) return;
            lastPrompt = json;
            lastPromptAt = now;

            Minecraft minecraft = Minecraft.getInstance();
            if (minecraft == null) return;
            minecraft.execute(() -> {
                if (minecraft.gui.screen() instanceof VBVRequiredModsScreen) return;
                VBVNav.open(new VBVRequiredModsScreen(minecraft.gui.screen(), required, checks));
            });
        } catch (Throwable t) {
            System.err.println("[VBV mods] the server's required mods message could not be read: " + t);
        }
    }

    /** The checks for a parsed message, against the mods list this server would be sent and every installed mod. */
    public static List<RequiredMods.Check> check(RequiredMods.Result required) {
        Map<String, String> listed = new HashMap<>();
        ModsList.Result mods = ModsListSender.build(ModServerContext.currentAddress());
        for (ModsList.Entry entry : mods.entries()) listed.put(entry.id(), entry.version());

        Map<String, String> installed = new HashMap<>();
        ModStore store = ModPlatform.store();
        if (store != null) {
            try {
                for (ModStore.Installed mod : store.installed()) {
                    if (mod.pkg() != null && mod.problems().isEmpty()) installed.put(mod.id(), mod.pkg().manifest.version);
                }
            } catch (Throwable t) {
                System.err.println("[VBV mods] could not read the installed mods: " + t);
            }
        }
        return RequiredMods.check(required, listed, installed);
    }
}

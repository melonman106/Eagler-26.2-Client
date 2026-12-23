package com.melonman106.vbvclient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

public final class VBVNav {
    private VBVNav() {}
    public static void open(Screen screen) { Minecraft.getInstance().setScreenAndShow(screen); }
    public static void openMultiplayer(Screen parent) { if (net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.isActive()) {
            net.lax1dude.eaglercraft.v1_8.sp.SingleplayerServerController26.prepareForRemoteMultiplayer();
        }
        net.minecraft.client.gui.screens.Screen targetScreen =
            Minecraft.getInstance().options.skipMultiplayerWarning
                ? new net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen(parent)
                : new net.minecraft.client.gui.screens.multiplayer.SafetyScreen(parent);
        Minecraft.getInstance().setScreenAndShow(targetScreen); }
    public static void openSingleplayer(Screen parent) { if (net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.isActive()) {
            net.lax1dude.eaglercraft.v1_8.mesh.MeshWorkerRuntime.prewarm();
            net.lax1dude.eaglercraft.v1_8.sp.SingleplayerServerController26.prewarmServerWorker();
        }
        if (net.lax1dude.eaglercraft.v1_8.minecraft.EaglerHosted.isActive()
                && net.lax1dude.eaglercraft.v1_8.sp.internal.ClientPlatformSingleplayer.isServerWorkerModeRequested()
                && net.lax1dude.eaglercraft.v1_8.sp.SingleplayerServerController26.getState()
                    != net.lax1dude.eaglercraft.v1_8.sp.SingleplayerServerController26.STATE_WORKER_IDLE) {
            Minecraft.getInstance().setScreenAndShow(new net.lax1dude.eaglercraft.v1_8.sp.gui.EaglerIntegratedServerStartupScreen(parent));
        } else {
            Minecraft.getInstance().setScreenAndShow(new net.minecraft.client.gui.screens.worldselection.SelectWorldScreen(parent));
        } }
    public static void openOptions(Screen parent) {  Minecraft.getInstance().setScreenAndShow(new net.minecraft.client.gui.screens.options.OptionsScreen(parent, Minecraft.getInstance().options)); }
}

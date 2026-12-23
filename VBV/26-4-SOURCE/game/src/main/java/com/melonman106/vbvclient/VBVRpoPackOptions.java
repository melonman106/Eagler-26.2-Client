package com.melonman106.vbvclient;

import com.melonman106.vbvclient.rpo.RpoPackResources;
import com.melonman106.vbvclient.rpo.RpoSession;
import java.util.stream.Stream;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.AlertScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.packs.PackSelectionScreen;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackRepository;

/**
 * The settings button on a resource pack's row: it opens that one pack's Respackopts options directly, in the same
 * corner where the delete button sits on imported packs in the Available list. Only a pack that ships a
 * {@code respackopts.json5} has a button.
 *
 * <p>The same screen class is used for the Data Packs screen of Create World, with a different repository; that screen
 * gets no buttons. The resource-pack screen owns the cached answers and the repository this class looks packs up in; this
 * class only draws the button, checks one pack and opens the existing option screens.</p>
 */
public final class VBVRpoPackOptions {
    /** The size of the row button, and of the delete button it sits in place of. */
    private static final int BUTTON_SIZE = 20;
    private static final int BUTTON_Y_OFFSET = 6;

    private static final Identifier BUTTON = Identifier.withDefaultNamespace("widget/button");
    private static final Identifier BUTTON_HIGHLIGHTED = Identifier.withDefaultNamespace("widget/button_highlighted");
    private static final Identifier CONFIG_ICON = Identifier.parse("vbvclient:textures/mods/mod-configuration.png");
    private static final Identifier CONFIG_ICON_HOVER = Identifier.parse("vbvclient:textures/mods/mod-configuration-hover.png");

    private VBVRpoPackOptions() {}

    /** Draws the Mod Menu-style settings button, with the brightened icon while it is hovered. */
    public static void drawButton(GuiGraphicsExtractor graphics, int x, int y, boolean hovered) {
        graphics.blitSprite(GuiPipeline.TEXTURED, hovered ? BUTTON_HIGHLIGHTED : BUTTON, x, y, BUTTON_SIZE, BUTTON_SIZE);
        Identifier icon = hovered ? CONFIG_ICON_HOVER : CONFIG_ICON;
        // The two uploads are 33x32 and 32x32; sample the whole icon into the same 16x16 area the
        // Mods screen's Config button uses, so both entry points look the same.
        int textureWidth = hovered ? 32 : 33;
        graphics.blit(GuiPipeline.TEXTURED, icon, x + 2, y + 2, 0, 0, 16, 16,
                textureWidth, 32, textureWidth, 32);
    }

    /** The button's x within a pack row, in the same corner as the delete button. */
    public static int x(int contentRight) {
        return contentRight - BUTTON_SIZE;
    }

    /** The button's y within a pack row, in the same corner as the delete button. */
    public static int y(int contentY) {
        return contentY + BUTTON_Y_OFFSET;
    }

    /** True when the mouse is on the 20x20 settings button at {@code x, y}. */
    public static boolean isOver(int x, int y, double mouseX, double mouseY) {
        return mouseX >= x && mouseX < x + BUTTON_SIZE && mouseY >= y && mouseY < y + BUTTON_SIZE;
    }

    /**
     * Whether this pack has a {@code respackopts.json5}. The check opens the pack but does not read the file (the
     * wrapper only reads it when a resource is asked for), so it is cheap once per pack. A pack whose options are
     * broken still has a button: pressing it explains the problem. The caller owns the cache.
     */
    public static boolean hasOptions(PackRepository repository, String packId) {
        if (repository == null || packId == null) return false;
        boolean found = false;
        try {
            Pack pack = repository.getPack(packId);
            if (pack != null) {
                try (Stream<PackResources> opened = pack.open()) {
                    found = opened.anyMatch(resource -> resource instanceof RpoPackResources);
                }
            }
        } catch (Throwable t) {
            System.err.println("[VBV rpo] could not check pack " + packId + " for options: " + t);
        }
        return found;
    }

    /** Opens the options of one pack directly; does nothing when the screen is not the resource-pack screen. */
    public static void open(Screen parent, String packId) {
        try {
            PackRepository repository = repositoryOf(parent);
            if (repository == null) return;
            Pack pack = repository.getPack(packId);
            if (pack == null) return;
            try (Stream<PackResources> opened = pack.open()) {
                RpoPackResources rpo = opened
                        .filter(RpoPackResources.class::isInstance)
                        .map(RpoPackResources.class::cast)
                        .findFirst().orElse(null);
                if (rpo == null) return;
                RpoSession session = new RpoSession(pack.getTitle().getString(), pack.getId(), rpo.info(),
                        repository.getSelectedIds().contains(pack.getId()));
                for (String problem : session.problems()) {
                    System.err.println("[VBV rpo] " + session.title() + ": " + problem);
                }
                if (!session.usable()) {
                    String error = session.info().error();
                    VBVNav.open(new AlertScreen(() -> VBVNav.open(parent),
                            Component.literal(session.title() + " options"),
                            Component.literal(error == null ? "The options of this pack could not be read." : error)));
                    return;
                }
                VBVNav.open(new VBVRpoConfigScreen(parent, session, null));
            }
        } catch (Throwable t) {
            System.err.println("[VBV rpo] the options of pack " + packId + " could not be opened: " + t);
        }
    }

    /** The client resource-pack repository, or null before Minecraft is ready. */
    public static PackRepository clientRepository() {
        try {
            Minecraft minecraft = Minecraft.getInstance();
            return minecraft == null ? null : minecraft.getResourcePackRepository();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * The repository to look packs up in: the one the resource-pack screen was built for, or the
     * client repository for other screens such as the Mods screen's imported-mod options.
     */
    private static PackRepository repositoryOf(Screen screen) {
        if (screen instanceof PackSelectionScreen packScreen) return packScreen.vbvResourcePackRepository();
        if (screen instanceof VBVModsScreen) return clientRepository();
        return null;
    }
}

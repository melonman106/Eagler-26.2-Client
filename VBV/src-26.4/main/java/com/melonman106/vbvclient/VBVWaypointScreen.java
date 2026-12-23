package com.melonman106.vbvclient;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class VBVWaypointScreen extends Screen {
    private final Screen parent;
    private final int blockX;
    private final int blockY;
    private final int blockZ;
    private final boolean fixedLocation;
    /** The map dimension the waypoint belongs to, or null to use the player's dimension. */
    private final String world;
    private EditBox nameBox;

    private VBVWaypointScreen(Screen parent, String world, int blockX, int blockY, int blockZ, boolean fixedLocation) {
        super(Component.literal("Mark Location"));
        this.parent = parent;
        this.world = world;
        this.blockX = blockX;
        this.blockY = blockY;
        this.blockZ = blockZ;
        this.fixedLocation = fixedLocation;
    }

    private VBVWaypointScreen(Screen parent) {
        this(parent, null, 0, 0, 0, false);
    }

    public static void openCreate(Screen parent) {
        VBVNav.open(new VBVWaypointScreen(parent));
    }

    /** Creates a waypoint at a chosen block instead of at the player, as the map's menu does. */
    public static void openCreate(Screen parent, int blockX, int blockY, int blockZ) {
        VBVNav.open(new VBVWaypointScreen(parent, null, blockX, blockY, blockZ, true));
    }

    /** Creates a waypoint in the dimension the map is showing, which may not be the player's. */
    public static void openCreate(Screen parent, String world, int blockX, int blockY, int blockZ) {
        VBVNav.open(new VBVWaypointScreen(parent, world, blockX, blockY, blockZ, true));
    }

    @Override
    protected void init() {
        super.init();
        nameBox = new EditBox(font, width / 2 - 120, height / 2 - 35, 240, 20, Component.literal("Name"));
        nameBox.setValue("Waypoint");
        addRenderableWidget(nameBox);
        addRenderableWidget(Button.builder(Component.literal("Save"), button -> save())
            .bounds(width / 2 - 105, height / 2 + 5, 100, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Cancel"), button -> VBVNav.open(parent))
            .bounds(width / 2 + 5, height / 2 + 5, 100, 20).build());
    }

    private void save() {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) return;
        String name = nameBox.getValue().trim();
        if (name.isEmpty()) name = "Waypoint";
        String id = name.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z0-9_-]+", "-") + "-" + System.nanoTime();
        int x = fixedLocation ? blockX : minecraft.player.blockPosition().getX();
        int y = fixedLocation ? blockY : minecraft.player.blockPosition().getY();
        int z = fixedLocation ? blockZ : minecraft.player.blockPosition().getZ();
        String targetWorld = fixedLocation && world != null ? world : VBVWorldMap.worldKey(minecraft);
        VBVWorldMap.addWaypoint(
            targetWorld,
            new VBVWaypoint(id, name, x, y, z)
        );
        VBVNav.open(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        graphics.fillGradient(0, 0, width, height, -1072689136, -804253680);
        String text = title.getString();
        graphics.text(font, text, width / 2 - font.width(text) / 2, height / 2 - 70, 0xFFFFFFFF, true);
        if (fixedLocation) {
            String coords = "X: " + blockX + " Y: " + blockY + " Z: " + blockZ;
            graphics.text(font, coords, width / 2 - font.width(coords) / 2, height / 2 + 34, 0xFFA0A0A0, false);
        }
        super.extractRenderState(graphics);
    }
}

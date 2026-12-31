package com.melonman106.vbvclient;

import com.mojang.blaze3d.platform.NativeImage;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerSkin;

/**
 * The explored-world map, laid out as a 1:1 copy of Xaero's World Map screen: a full-screen map,
 * the settings gear in the top-left corner, one column of icon buttons on each side, the cursor
 * coordinates above the map, the zoom level below it and the Xaero compass in the top-right corner.
 *
 * <p>The icon positions, sizes, colours, hover lift, tooltip box and right-click menu follow the
 * original screen's own drawing code, and the icons come from the map's own GUI sheet. Terrain is
 * painted into one cached texture and only repainted when the view moves, the zoom changes or new
 * terrain is recorded, so an idle map costs a single blit per frame.</p>
 */
public final class VBVWorldMapScreen extends Screen {
    private static final Identifier VIEW_ID = Identifier.fromNamespaceAndPath("vbvclient", "worldmap/view");
    /** The original's GUI sheet: buttons are 16x16 or 20x20 slices of this 256x256 image. */
    private static final Identifier XAERO_GUI =
        Identifier.parse("vbvclient:textures/gui/xaero_worldmap_gui.png");
    private static final int ICON_IDLE = 0xFFFCFCFC;
    private static final int ICON_HOVER = 0xFFE6E6E6;
    private static final int ICON_DISABLED = 0xFF404040;
    private static final int TOOLTIP_BG = 0xC8000000;
    private static final int MENU_BG = 0xC8000000;
    private static final int MENU_HOVER = 0xFFFFD700;
    private static final int MENU_LINE = 0xFF323232;
    private static final int MENU_TRIM = 0xFFA0A0A0;
    private static final int MAP_BACKGROUND = 0xFF070709;
    private static final int MENU_ROW = 11;
    /** Xaero's zoom limits and wheel step. */
    private static final double MIN_SCALE = 0.0625D;
    private static final double MAX_SCALE = VBVMapPainter.MAX_SCALE;
    private static final double WHEEL_STEP = 1.2D;
    private static final String[] MENU_OPTIONS = {
        "Create Waypoint Here", "Waypoints", "Centre on Player", "Export Map Backup",
        "Import Map Backup", "Settings"
    };

    private String viewWorld = "";
    private double centerX;
    private double centerZ;
    private double scale = 1.0D;
    private boolean follow = true;
    private boolean showPlayers = true;
    /** Last camera position and zoom per dimension, so a return visit lands where it was left. */
    private final Map<String, double[]> viewState = new HashMap<>();
    /** True when the viewed dimension has at least one chunk of sampled terrain. */
    private boolean hasTerrain;
    /** Chunks the last paint actually drew. Zero tells the player the view has no data. */
    private int drawnChunks;

    private int viewW;
    private int viewH;
    private VBVDynamicTexture view;
    private String viewError = "";
    private boolean repaint = true;
    private double paintedCenterX = Double.NaN;
    private double paintedCenterZ = Double.NaN;
    private double paintedScale = Double.NaN;
    private int paintedVersion = -1;
    private String paintedWorld = "";

    private boolean dragging;
    private final List<MapButton> mapButtons = new ArrayList<>();
    private MapButton renderWaypointsButton;
    private MapButton playersButton;
    private MapButton dimensionButton;
    private MapButton caveButton;
    private boolean draggingCaveLayer;
    private boolean caveLayerChanged;

    private String hoveredPlayerName;

    private boolean menuOpen;
    private int menuX;
    private int menuY;
    private int menuBlockX;
    private int menuBlockZ;
    private int menuBlockY = Integer.MIN_VALUE;

    private final int[] columnSample = VBVMapPainter.newColumnScratch();
    private int[] frame = new int[0];

    public VBVWorldMapScreen(Screen parent) {
        this(parent, Double.NaN, Double.NaN);
    }

    public VBVWorldMapScreen(Screen parent, double focusX, double focusZ) {
        super(Component.literal("World Map"));
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        if (Double.isNaN(focusX) || Double.isNaN(focusZ)) {
            this.centerX = player == null ? 0 : player.getX();
            this.centerZ = player == null ? 0 : player.getZ();
        } else {
            this.centerX = focusX;
            this.centerZ = focusZ;
        }
        this.viewWorld = VBVWorldMap.worldKey(minecraft);
        // A saved map for a dimension the player is not standing in still loads, as it does in the original.
        VBVWorldMap.loadForView(this.viewWorld);
        // Opening the map is what turns terrain sampling on; until then it costs nothing while walking.
        if (!VBVWorldMap.isTerrainCaptureEnabled()) {
            VBVWorldMap.setTerrainCaptureEnabled(true);
            VBVWorldMap.captureCurrentChunk();
            VBVConfigStore.saveAll();
        }
    }

    /** A borderless 16x16 or 20x20 icon button, exactly like the original map's buttons. */
    private static final class MapButton extends Button {
        private int iconU;
        private int iconV;
        private final int iconW;
        private final int iconH;

        MapButton(int x, int y, int w, int h, int iconU, int iconV, int iconW, int iconH,
                  String label, Button.OnPress press) {
            super(x, y, w, h, Component.literal(label), press, DEFAULT_NARRATION);
            this.iconU = iconU;
            this.iconV = iconV;
            this.iconW = iconW;
            this.iconH = iconH;
        }

        void setIcon(int u, int v) {
            this.iconU = u;
            this.iconV = v;
        }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics) {
            int mouseX = graphics.mouseX();
            int mouseY = graphics.mouseY();
            float a = 0.0F;
            int iconX = getX() + getWidth() / 2 - iconW / 2;
            int iconY = getY() + getHeight() / 2 - iconH / 2;
            int tint = active ? ((this.isHovered() || this.isFocused()) ? ICON_HOVER : ICON_IDLE) : ICON_DISABLED;
            if (active && (this.isHovered() || this.isFocused())) {
                iconY--;
            }
            graphics.blit(GuiPipeline.TEXTURED, XAERO_GUI, iconX, iconY,
                (float) iconU, (float) iconV, iconW, iconH, 256, 256, tint);
        }
    }

    private MapButton addMapButton(int x, int y, int w, int h, int u, int v, int iconW, int iconH,
                                   String label, Button.OnPress press) {
        MapButton button = new MapButton(x, y, w, h, u, v, iconW, iconH, label, press);
        mapButtons.add(button);
        addRenderableWidget(button);
        return button;
    }

    private void recenterOnPlayer() {
        Player player = Minecraft.getInstance().player;
        if (player != null) {
            centerX = player.getX();
            centerZ = player.getZ();
        }
        follow = true;
    }

    private void zoomBy(double factor) {
        scale = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale * factor));
    }

    private String currentWorld() {
        return VBVWorldMap.worldKey(Minecraft.getInstance());
    }

    private static String dimensionLabel(String dimension) {
        return switch (dimension) {
            case "minecraft:overworld" -> "Overworld";
            case "minecraft:the_nether" -> "The Nether";
            case "minecraft:the_end" -> "The End";
            default -> {
                String label = dimension.replace("minecraft:", "");
                if (label.isEmpty()) {
                    yield dimension;
                }
                yield Character.toUpperCase(label.charAt(0)) + label.substring(1);
            }
        };
    }


    private void cycleDimension() {
        String current = currentWorld();
        int index = -1;
        String shown = VBVWorldMap.dimensionOf(viewWorld);
        for (int i = 0; i < VBVWorldMap.DIMENSIONS.size(); i++) {
            if (shown.equals(VBVWorldMap.DIMENSIONS.get(i))) {
                index = i;
                break;
            }
        }
        rememberView();
        viewWorld = VBVWorldMap.withDimension(current,
            VBVWorldMap.DIMENSIONS.get((index + 1) % VBVWorldMap.DIMENSIONS.size()));
        VBVWorldMap.loadForView(viewWorld);
        follow = viewWorld.equals(current);
        if (follow) {
            recenterOnPlayer();
        } else {
            // Nether coordinates are one eighth of the Overworld's, so keeping the old centre
            // looks at empty space even when the other dimension has recorded terrain.
            focusRecordedTerrain(viewWorld);
        }
        repaint = true;
        refreshButtons();
    }

    private void rememberView() {
        if (viewWorld != null && !viewWorld.isEmpty()) {
            viewState.put(viewWorld, new double[] {centerX, centerZ, scale});
        }
    }

    /**
     * Puts the camera on real map data in the new dimension: the place it was last left, or the
     * explored chunk closest to the current centre when there is no saved position.
     */
    private void focusRecordedTerrain(String world) {
        double[] saved = viewState.get(world);
        if (saved != null) {
            centerX = saved[0];
            centerZ = saved[1];
            scale = saved[2];
            return;
        }
        Set<Long> explored = VBVWorldMap.explored(world);
        if (explored.isEmpty()) {
            return;
        }
        long nearest = Long.MIN_VALUE;
        double nearestDistance = Double.MAX_VALUE;
        for (long key : explored) {
            double chunkX = VBVWorldMap.chunkX(key) * 16.0D + 8.0D;
            double chunkZ = VBVWorldMap.chunkZ(key) * 16.0D + 8.0D;
            double dx = chunkX - centerX;
            double dz = chunkZ - centerZ;
            double distance = dx * dx + dz * dz;
            if (distance < nearestDistance) {
                nearestDistance = distance;
                nearest = key;
            }
        }
        if (nearest != Long.MIN_VALUE) {
            centerX = VBVWorldMap.chunkX(nearest) * 16.0D + 8.0D;
            centerZ = VBVWorldMap.chunkZ(nearest) * 16.0D + 8.0D;
        }
    }

    private void toggleWaypoints() {
        VBVWorldMapOptions.toggleWaypoints();
        VBVConfigStore.saveAll();
        refreshButtons();
    }

    private void togglePlayers() {
        showPlayers = !showPlayers;
        refreshButtons();
    }

    private void refreshButtons() {
        String shownDimension = VBVWorldMap.dimensionOf(viewWorld);
        if (dimensionButton != null) {
            dimensionButton.setMessage(Component.literal("Dimension: " + dimensionLabel(shownDimension)));
        }
        if (renderWaypointsButton != null) {
            renderWaypointsButton.setIcon(VBVWorldMapOptions.waypoints ? 229 : 213, 48);
            renderWaypointsButton.setMessage(Component.literal(
                VBVWorldMapOptions.waypoints ? "Hide Waypoints" : "Show Waypoints"));
        }
        if (playersButton != null) {
            playersButton.setMessage(Component.literal(showPlayers ? "Hide Players" : "Show Players"));
        }
        if (caveButton != null) {
            caveButton.setMessage(Component.literal(VBVWorldMapOptions.caveMode
                ? "Cave Mode: ON (Y " + VBVWorldMapOptions.caveLayer + ")"
                : "Cave Mode: OFF"));
        }
    }

    private int minCaveLayer() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level == null ? -64 : minecraft.level.getMinY();
    }

    private int maxCaveLayer() {
        Minecraft minecraft = Minecraft.getInstance();
        return minecraft.level == null ? 319 : minecraft.level.getMaxY();
    }

    private void toggleCaveMode() {
        VBVWorldMapOptions.toggleCaveMode();
        if (VBVWorldMapOptions.caveMode) {
            // Keep the layer the player picked last time; the slider starts at the saved value.
            VBVWorldMap.setCaveLayer(Math.max(minCaveLayer(),
                Math.min(maxCaveLayer(), VBVWorldMapOptions.caveLayer)));
            if (viewWorld.equals(currentWorld())) {
                VBVWorldMap.captureCaveAroundPlayer(2);
            }
        }
        repaint = true;
        refreshButtons();
        VBVConfigStore.saveAll();
    }

    private void setCaveLayer(int layer) {
        int clamped = Math.max(minCaveLayer(), Math.min(maxCaveLayer(), layer));
        if (clamped == VBVWorldMapOptions.caveLayer) {
            return;
        }
        VBVWorldMap.setCaveLayer(clamped);
        if (viewWorld.equals(currentWorld())) {
            // Only the chunk under the player while dragging: a full ring on every mouse move
            // would sample thousands of blocks per frame. The ring is filled on release.
            VBVWorldMap.captureCaveAroundPlayer(0);
        }
        caveLayerChanged = true;
        repaint = true;
        refreshButtons();
    }

    private boolean caveSliderVisible() {
        return VBVWorldMapOptions.caveMode && height >= 240;
    }

    private int caveSliderTop() {
        return 40;
    }

    private int caveSliderBottom() {
        return Math.max(caveSliderTop() + 20, height - 140);
    }

    private int caveLayerToY(int layer) {
        int min = minCaveLayer();
        int max = maxCaveLayer();
        double fraction = (layer - min) / (double) Math.max(1, max - min);
        fraction = Math.max(0.0D, Math.min(1.0D, fraction));
        return caveSliderBottom() - (int) Math.round(fraction * (caveSliderBottom() - caveSliderTop()));
    }

    private boolean onCaveSlider(double x, double y) {
        return caveSliderVisible() && x >= 0 && x <= 48
            && y >= caveSliderTop() - 4 && y <= caveSliderBottom() + 4;
    }

    private void setCaveLayerAt(double mouseY) {
        int top = caveSliderTop();
        int bottom = caveSliderBottom();
        double fraction = (bottom - mouseY) / (double) Math.max(1, bottom - top);
        fraction = Math.max(0.0D, Math.min(1.0D, fraction));
        setCaveLayer(minCaveLayer() + (int) Math.round(fraction * (maxCaveLayer() - minCaveLayer())));
    }

    /** A small vertical slider on the left edge, like the layer control of the original map. */
    private void drawCaveSlider(GuiGraphicsExtractor graphics) {
        if (!caveSliderVisible()) {
            return;
        }
        int x = 4;
        int top = caveSliderTop();
        int bottom = caveSliderBottom();
        graphics.fill(x, top, x + 2, bottom, 0xC0000000);
        for (int mark = top; mark <= bottom; mark += 16) {
            graphics.fill(x - 1, mark, x + 3, mark + 1, 0x40FFFFFF);
        }
        int knob = caveLayerToY(VBVWorldMapOptions.caveLayer);
        graphics.fill(x - 2, knob - 2, x + 5, knob + 3, 0xFFFFFFFF);
        graphics.outline(x - 3, knob - 3, 9, 7, 0xFF000000);
        String label = "Y " + VBVWorldMapOptions.caveLayer;
        int labelX = 16;
        int labelY = Math.max(2, Math.min(height - 12, knob - 4));
        graphics.fill(labelX - 1, labelY - 1, labelX + font.width(label) + 1, labelY + 9, 0x66000000);
        graphics.text(font, label, labelX, labelY, 0xFFFFFFFF, true);
    }

    @Override
    protected void init() {
        super.init();
        mapButtons.clear();
        int newW = Math.max(1, width);
        int newH = Math.max(1, height);
        if (view == null || newW != viewW || newH != viewH) {
            createView(newW, newH);
        }

        addMapButton(0, 0, 30, 30, 113, 0, 20, 20, "Settings",
            button -> VBVNav.open(new VBVWorldMapSettingsScreen(this)));
        dimensionButton = addMapButton(0, height - 60, 20, 20, 197, 80, 16, 16,
            "Dimension: " + dimensionLabel(VBVWorldMap.dimensionOf(viewWorld)), button -> cycleDimension());
        // The original's other left-edge buttons. They stay visible in their greyed-out state,
        // with a tooltip, so the column matches the screen the layout was copied from.
        caveButton = addMapButton(0, height - 40, 20, 20, 229, 64, 16, 16,
            "Cave Mode", button -> toggleCaveMode());
        MapButton hopButton = addMapButton(0, height - 100, 20, 20, 213, 80, 16, 16,
            "Hop to Waypoint (not available)", button -> { });
        hopButton.active = false;
        MapButton cameraButton = addMapButton(0, height - 120, 20, 20, 229, 80, 16, 16,
            "Attached Camera (not available)", button -> { });
        cameraButton.active = false;

        addMapButton(width - 20, height - 20, 20, 20, 213, 0, 16, 16, "Waypoints",
            button -> VBVNav.open(new VBVWaypointsScreen(this)));
        renderWaypointsButton = addMapButton(width - 20, height - 40, 20, 20,
            VBVWorldMapOptions.waypoints ? 229 : 213, 48, 16, 16,
            VBVWorldMapOptions.waypoints ? "Hide Waypoints" : "Show Waypoints",
            button -> toggleWaypoints());
        playersButton = addMapButton(width - 20, height - 60, 20, 20, 197, 32, 16, 16,
            showPlayers ? "Hide Players" : "Show Players", button -> togglePlayers());
        MapButton radarButton = addMapButton(width - 20, height - 80, 20, 20, 229, 32, 16, 16,
            "Radar (not available)", button -> { });
        radarButton.active = false;
        MapButton claimsButton = addMapButton(width - 20, height - 100, 20, 20, 213, 64, 16, 16,
            "Claims (not available)", button -> { });
        claimsButton.active = false;
        addMapButton(width - 20, height - 120, 20, 20, 133, 0, 16, 16, "Export Map Backup",
            button -> VBVWorldMap.exportBackup(viewWorld));
        addMapButton(width - 20, height - 140, 20, 20, 197, 0, 16, 16, "Keybinds",
            button -> VBVNav.open(new VBVKeybindConfigScreen(this)));
        addMapButton(width - 20, height - 160, 20, 20, 181, 0, 16, 16, "Zoom Out",
            button -> zoomBy(1.0D / WHEEL_STEP));
        addMapButton(width - 20, height - 180, 20, 20, 165, 0, 16, 16, "Zoom In",
            button -> zoomBy(WHEEL_STEP));
        refreshButtons();

        if (viewWorld.isEmpty()) {
            viewWorld = currentWorld();
        }
        VBVWorldMap.loadForView(viewWorld);
        if (VBVWorldMapOptions.caveMode) {
            VBVWorldMap.setCaveLayer(Math.max(minCaveLayer(),
                Math.min(maxCaveLayer(), VBVWorldMapOptions.caveLayer)));
            if (viewWorld.equals(currentWorld())) {
                VBVWorldMap.captureCaveAroundPlayer(2);
            }
        }
        repaint = true;
    }

    private void createView(int w, int h) {
        releaseView();
        viewW = w;
        viewH = h;
        frame = new int[w * h];
        repaint = true;
        try {
            view = new VBVDynamicTexture(() -> "VBV world map", w, h, false);
            view.register(Minecraft.getInstance().getTextureManager(), VIEW_ID);
            viewError = "";
        } catch (Throwable t) {
            view = null;
            viewError = "Map view could not start: " + t;
            System.err.println("[VBV World Map] " + viewError);
        }
    }

    private void releaseView() {
        if (view != null) {
            Minecraft.getInstance().getTextureManager().release(VIEW_ID);
            view.close();
            view = null;
        }
    }

    @Override
    public void removed() {
        dragging = false;
        releaseView();
        super.removed();
    }

    private int blockXAt(double mouseX) {
        return (int) Math.floor(centerX + (mouseX - width / 2.0D) / scale);
    }

    private int blockZAt(double mouseY) {
        return (int) Math.floor(centerZ + (mouseY - height / 2.0D) / scale);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (menuOpen) {
            int option = menuOptionAt(event.x(), event.y());
            menuOpen = false;
            if (option >= 0) {
                runMenuOption(option);
            }
            return true;
        }
        if (super.mouseClicked(event, doubleClick)) {
            return true;
        }
        // 26.4.1 numbers mouse buttons like SDL: 1 is left, 3 is right (isLeftMouse/isRightMouse).
        if (event.isLeftMouse() && VBVWorldMapOptions.caveMode && onCaveSlider(event.x(), event.y())) {
            draggingCaveLayer = true;
            setCaveLayerAt(event.y());
            return true;
        }
        if (event.isRightMouse()) {
            openMenu((int) event.x(), (int) event.y());
            return true;
        }
        if (event.isLeftMouse()) {
            if (doubleClick) {
                recenterOnPlayer();
                return true;
            }
            dragging = true;
            follow = false;
            return true;
        }
        return false;
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
        if (draggingCaveLayer) {
            setCaveLayerAt(event.y());
            return true;
        }
        if (dragging) {
            centerX -= dragX / scale;
            centerZ -= dragY / scale;
            return true;
        }
        return super.mouseDragged(event, dragX, dragY);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        dragging = false;
        if (draggingCaveLayer) {
            draggingCaveLayer = false;
            if (caveLayerChanged) {
                caveLayerChanged = false;
                if (viewWorld.equals(currentWorld())) {
                    VBVWorldMap.captureCaveAroundPlayer(2);
                }
                VBVConfigStore.saveAll();
            }
        }
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY == 0.0D) {
            return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }
        if (VBVWorldMapOptions.caveMode && onCaveSlider(mouseX, mouseY)) {
            setCaveLayer(VBVWorldMapOptions.caveLayer + (scrollY > 0.0D ? 1 : -1));
            if (viewWorld.equals(currentWorld())) {
                VBVWorldMap.captureCaveAroundPlayer(2);
            }
            if (caveLayerChanged) {
                caveLayerChanged = false;
                VBVConfigStore.saveAll();
            }
            return true;
        }
        double factor = Math.pow(WHEEL_STEP, Math.max(-4.0D, Math.min(4.0D, scrollY)));
        if (follow) {
            zoomBy(factor);
            return true;
        }
        // Keep the block under the cursor where it is, like the original map.
        double relX = mouseX - width / 2.0D;
        double relY = mouseY - height / 2.0D;
        double blockX = centerX + relX / scale;
        double blockZ = centerZ + relY / scale;
        zoomBy(factor);
        centerX = blockX - relX / scale;
        centerZ = blockZ - relY / scale;
        return true;
    }

    private void openMenu(int x, int y) {
        menuOpen = true;
        menuX = Math.max(2, Math.min(x, width - menuWidth() - 2));
        menuY = Math.min(y, height - MENU_OPTIONS.length * MENU_ROW - 2);
        menuBlockX = blockXAt(x);
        menuBlockZ = blockZAt(y);
        menuBlockY = VBVWorldMapOptions.caveMode
            ? VBVWorldMapOptions.caveLayer
            : surfaceY(menuBlockX, menuBlockZ);
    }

    private int menuWidth() {
        int widest = 0;
        for (String option : MENU_OPTIONS) {
            widest = Math.max(widest, font.width(option));
        }
        return Math.max(110, Math.min(220, widest + 16));
    }

    private int menuOptionAt(double x, double y) {
        int width = menuWidth();
        if (x < menuX || x >= menuX + width || y < menuY || y >= menuY + MENU_OPTIONS.length * MENU_ROW) {
            return -1;
        }
        return (int) ((y - menuY) / MENU_ROW);
    }

    private void runMenuOption(int option) {
        switch (option) {
            case 0:
                VBVWaypointScreen.openCreate(this, viewWorld, menuBlockX,
                    menuBlockY == Integer.MIN_VALUE ? 64 : menuBlockY, menuBlockZ);
                break;
            case 1:
                VBVNav.open(new VBVWaypointsScreen(this));
                break;
            case 2:
                recenterOnPlayer();
                break;
            case 3:
                VBVWorldMap.exportBackup(viewWorld);
                break;
            case 4:
                VBVWorldMap.importBackup();
                break;
            case 5:
                VBVNav.open(new VBVWorldMapSettingsScreen(this));
                break;
            default:
                break;
        }
    }

    private int surfaceY(int blockX, int blockZ) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) {
            return Integer.MIN_VALUE;
        }
        if (!minecraft.level.hasChunkAt(new BlockPos(blockX, minecraft.level.getMinY(), blockZ))) {
            return Integer.MIN_VALUE;
        }
        return VBVWorldMap.surfaceSampleY(minecraft.level, blockX, blockZ);
    }

    /** Repaints the cached texture when anything that affects it changed. */
    private void paintIfNeeded(String world, Set<Long> explored) {
        if (view == null) {
            return;
        }
        int version = VBVWorldMap.dataVersion();
        if (!repaint && version == paintedVersion && scale == paintedScale && centerX == paintedCenterX
            && centerZ == paintedCenterZ && world.equals(paintedWorld)) {
            return;
        }
        try {
            paint(world, explored);
            view.upload();
            repaint = false;
            paintedVersion = version;
            paintedScale = scale;
            paintedCenterX = centerX;
            paintedCenterZ = centerZ;
            paintedWorld = world;
        } catch (Throwable t) {
            viewError = "Map view failed: " + t;
            System.err.println("[VBV World Map] " + viewError);
            releaseView();
        }
    }

    private void paint(String world, Set<Long> explored) {
        hasTerrain = VBVWorldMapOptions.caveMode
            ? VBVWorldMap.hasCaveData(world)
            : VBVWorldMap.hasTerrainData(world);
        if (VBVWorldMapOptions.caveMode) {
            drawnChunks = VBVMapPainter.paint(frame, viewW, viewH, centerX, centerZ, scale, MAP_BACKGROUND, explored,
                key -> VBVWorldMap.caveTerrain(world, key), columnSample);
        } else {
            drawnChunks = VBVMapPainter.paint(frame, viewW, viewH, centerX, centerZ, scale, MAP_BACKGROUND, explored,
                key -> VBVWorldMap.terrain(world, key), columnSample);
        }
        NativeImage pixels = view.getPixels();
        int index = 0;
        for (int y = 0; y < viewH; y++) {
            for (int x = 0; x < viewW; x++) {
                pixels.setPixelABGR(x, y, frame[index++]);
            }
        }
    }

    private double screenX(double blockX) {
        return width / 2.0D + (blockX - centerX) * scale;
    }

    private double screenZ(double blockZ) {
        return height / 2.0D + (blockZ - centerZ) * scale;
    }

    private void drawGrid(GuiGraphicsExtractor graphics) {
        if (!VBVWorldMapOptions.chunkGrid || 16.0D * scale < 12.0D) {
            return;
        }
        double halfBlocksX = width / (2.0D * scale);
        double halfBlocksZ = height / (2.0D * scale);
        double firstX = Math.ceil((centerX - halfBlocksX) / 16.0D) * 16.0D;
        for (double blockX = firstX; blockX <= centerX + halfBlocksX; blockX += 16.0D) {
            int x = (int) Math.round(screenX(blockX));
            if (x < 0 || x >= width) {
                continue;
            }
            int color = (long) blockX % 128L == 0L ? 0x44FFFFFF : 0x22FFFFFF;
            graphics.fill(x, 0, x + 1, height, color);
        }
        double firstZ = Math.ceil((centerZ - halfBlocksZ) / 16.0D) * 16.0D;
        for (double blockZ = firstZ; blockZ <= centerZ + halfBlocksZ; blockZ += 16.0D) {
            int z = (int) Math.round(screenZ(blockZ));
            if (z < 0 || z >= height) {
                continue;
            }
            int color = (long) blockZ % 128L == 0L ? 0x44FFFFFF : 0x22FFFFFF;
            graphics.fill(0, z, width, z + 1, color);
        }
    }

    private void drawWaypoints(GuiGraphicsExtractor graphics, String world) {
        if (!VBVWorldMapOptions.waypoints) {
            return;
        }
        for (VBVWaypoint waypoint : VBVWorldMap.waypoints(world).values()) {
            int x = (int) Math.round(screenX(waypoint.x()));
            int z = (int) Math.round(screenZ(waypoint.z()));
            if (x < -12 || x > width + 12 || z < 0 || z > height) {
                continue;
            }
            diamond(graphics, x, z, 5, 0xFF101014);
            diamond(graphics, x, z, 4, 0xFFE8B44A);
            diamond(graphics, x, z, 2, 0xFFFFF4C4);
            if (VBVWorldMapOptions.waypointNames) {
                String name = waypoint.name();
                int labelX = x - font.width(name) / 2;
                labelX = Math.max(1, Math.min(width - font.width(name) - 1, labelX));
                int labelY = Math.min(height - 9, z + 7);
                graphics.text(font, name, labelX, labelY, 0xFFFFFFFF, true);
            }
        }
    }

    private static void diamond(GuiGraphicsExtractor graphics, int cx, int cy, int radius, int color) {
        for (int dy = -radius; dy <= radius; dy++) {
            int half = radius - Math.abs(dy);
            graphics.fill(cx - half, cy + dy, cx + half + 1, cy + dy + 1, color);
        }
    }

    private void drawPlayer(GuiGraphicsExtractor graphics, Player player, int mouseX, int mouseY) {
        if (player != null) {
            drawPlayerHead(graphics, player, mouseX, mouseY);
        }
    }

    private void drawOtherPlayers(GuiGraphicsExtractor graphics, Player self, int mouseX, int mouseY) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!showPlayers || minecraft.level == null) {
            return;
        }
        for (Player other : minecraft.level.players()) {
            if (other != self) {
                drawPlayerHead(graphics, other, mouseX, mouseY);
            }
        }
    }

    /** The player's face with a one-pixel white outline. The username appears only while it is hovered. */
    private void drawPlayerHead(GuiGraphicsExtractor graphics, Player player, int mouseX, int mouseY) {
        int px = (int) Math.round(screenX(player.getX()));
        int pz = (int) Math.round(screenZ(player.getZ()));
        if (px < -12 || px > width + 12 || pz < -12 || pz > height + 12) {
            return;
        }
        int left = px - 4;
        int top = pz - 4;
        int size = 8;
        // Four strips, not a filled square: a transparent hat pixel must not show white through the face.
        graphics.fill(left - 1, top - 1, left + size + 1, top, 0xFFFFFFFF);
        graphics.fill(left - 1, top + size, left + size + 1, top + size + 1, 0xFFFFFFFF);
        graphics.fill(left - 1, top, left, top + size, 0xFFFFFFFF);
        graphics.fill(left + size, top, left + size + 1, top + size, 0xFFFFFFFF);
        // Player has no skin of its own; the client-side subclass does.
        PlayerSkin skin = player instanceof AbstractClientPlayer clientPlayer ? clientPlayer.getSkin() : null;
        Identifier texture = skin != null && skin.body() != null ? skin.body().texturePath() : null;
        if (texture != null) {
            VBVUi.head(graphics, texture, left, top, size);
        } else {
            graphics.fill(left, top, left + size, top + size, 0xFF8A8A8A);
        }
        if (!menuOpen && mouseX >= left - 1 && mouseX < left + size + 1
            && mouseY >= top - 1 && mouseY < top + size + 1) {
            hoveredPlayerName = player.getName().getString();
        }
    }

    private void drawTextWithBackground(GuiGraphicsExtractor graphics, String text, int centerX, int y) {
        int textWidth = font.width(text);
        int x = centerX - textWidth / 2;
        graphics.fill(x - 1, y - 1, x + textWidth + 1, y + 9, 0x66000000);
        graphics.text(font, text, x, y, 0xFFFFFFFF, false);
    }

    private void drawChrome(GuiGraphicsExtractor graphics, double mouseX, double mouseY) {
        int blockX = blockXAt(mouseX);
        int blockZ = blockZAt(mouseY);
        int blockY = VBVWorldMapOptions.caveMode
            ? VBVWorldMapOptions.caveLayer
            : (viewWorld.equals(currentWorld()) ? surfaceY(blockX, blockZ) : Integer.MIN_VALUE);
        if (VBVWorldMapOptions.coordinates) {
            String coords = blockY == Integer.MIN_VALUE
                ? "X: " + blockX + " Z: " + blockZ
                : "X: " + blockX + " Y: " + blockY + " Z: " + blockZ;
            drawTextWithBackground(graphics, coords, width / 2, 2);
        }
        if (VBVWorldMapOptions.zoomLabel) {
            String zoom = (double) Math.round(scale * 1000.0D) / 1000.0D + "x";
            drawTextWithBackground(graphics, zoom, width / 2, height - 12);
        }
        // The compass button in the top-right corner of the original screen.
        graphics.blit(GuiPipeline.TEXTURED, XAERO_GUI, width - 34, 2, 0.0F, 37.0F, 32, 32, 256, 256);
        if (!viewError.isEmpty()) {
            String error = VBVUi.fit(font, viewError, width - 20);
            drawTextWithBackground(graphics, error, width / 2, 24);
        }
    }

    /** Explains a view that has no recorded chunks, for example after panning away. */
    private void drawNoAreaNote(GuiGraphicsExtractor graphics) {
        String note = VBVWorldMapOptions.caveMode
            ? "No cave data in this view at Y " + VBVWorldMapOptions.caveLayer
                + ". Zoom out or walk nearby with Cave Mode on."
            : "No recorded map in this view. Zoom out or visit this area.";
        drawTextWithBackground(graphics, VBVUi.fit(font, note, width - 20), width / 2, height / 2);
    }

    /** Explains a blank map instead of leaving the player looking at a black screen. */
    private void drawEmptyNote(GuiGraphicsExtractor graphics, boolean noChunks) {
        String dimension = dimensionLabel(VBVWorldMap.dimensionOf(viewWorld));
        String note;
        if (VBVWorldMapOptions.caveMode) {
            note = noChunks
                ? "No cave data for " + dimension + " yet. Walk nearby with Cave Mode on."
                : "Cave layer Y " + VBVWorldMapOptions.caveLayer + " is not recorded here. Walk nearby with Cave Mode on.";
        } else {
            note = noChunks
                ? "No map data for " + dimension + " yet. Visit it to record the terrain."
                : "Terrain for " + dimension + " is not recorded yet. Walk through it again to record it.";
        }
        drawTextWithBackground(graphics, VBVUi.fit(font, note, width - 20), width / 2, height / 2);
    }

    private void drawTooltip(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        for (MapButton button : mapButtons) {
            if (!(button.isHovered() || button.isFocused())) {
                continue;
            }
            String label = button.getMessage().getString();
            int boxWidth = font.width(label) + 20;
            int x = mouseX + 12;
            int y = mouseY + 10;
            if (x + boxWidth > width - 2) {
                x = mouseX - 12 - boxWidth;
            }
            if (y + 20 > height - 2) {
                y = mouseY - 10 - 20;
            }
            x = Math.max(2, Math.min(width - boxWidth - 2, x));
            y = Math.max(2, Math.min(height - 22, y));
            graphics.fill(x, y, x + boxWidth, y + 20, TOOLTIP_BG);
            graphics.text(font, label, x + 10, y + 6, 0xFFFFFFFF, false);
            return;
        }
    }

    private void drawMenu(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (!menuOpen) {
            return;
        }
        int boxWidth = menuWidth();
        int total = MENU_OPTIONS.length * MENU_ROW;
        int hovered = menuOptionAt(mouseX, mouseY);
        graphics.fill(menuX, menuY, menuX + boxWidth, menuY + total, MENU_BG);
        for (int i = 0; i < MENU_OPTIONS.length; i++) {
            int rowY = menuY + i * MENU_ROW;
            if (i == hovered) {
                graphics.fill(menuX + 1, rowY, menuX + boxWidth - 1, rowY + MENU_ROW, MENU_HOVER);
            }
            graphics.fill(menuX + 1, rowY, menuX + boxWidth - 1, rowY + 1, MENU_LINE);
            String option = MENU_OPTIONS[i];
            int textX = menuX + boxWidth / 2 - font.width(option) / 2;
            graphics.text(font, option, textX, rowY + 2, 0xFFFFFFFF, false);
        }
        graphics.outline(menuX, menuY, boxWidth, total, MENU_TRIM);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        graphics.fill(0, 0, width, height, MAP_BACKGROUND);
        Minecraft minecraft = Minecraft.getInstance();
        Player player = minecraft.player;
        String current = currentWorld();
        if (follow && !viewWorld.equals(current)) {
            viewWorld = current;
            repaint = true;
            refreshButtons();
        }
        if (follow && player != null && !dragging && viewWorld.equals(current)) {
            double dx = player.getX() - centerX;
            double dz = player.getZ() - centerZ;
            // Only recenter once the player is visibly off-centre, which avoids a repaint every frame.
            double threshold = Math.max(16.0D, 36.0D / (scale * scale));
            if (dx * dx + dz * dz > threshold) {
                centerX = player.getX();
                centerZ = player.getZ();
            }
        }

        Set<Long> explored = VBVWorldMap.explored(viewWorld);
        paintIfNeeded(viewWorld, explored);
        if (view != null) {
            graphics.blit(GuiPipeline.TEXTURED, VIEW_ID, 0, 0, 0.0F, 0.0F,
                viewW, viewH, viewW, viewH);
        }
        drawGrid(graphics);
        drawWaypoints(graphics, viewWorld);
        hoveredPlayerName = null;
        if (viewWorld.equals(current)) {
            drawOtherPlayers(graphics, player, mouseX, mouseY);
            drawPlayer(graphics, player, mouseX, mouseY);
        }
        drawChrome(graphics, mouseX, mouseY);
        drawCaveSlider(graphics);
        if (explored.isEmpty() || !hasTerrain) {
            drawEmptyNote(graphics, explored.isEmpty());
        } else if (drawnChunks == 0) {
            drawNoAreaNote(graphics);
        }
        super.extractRenderState(graphics);
        if (!menuOpen) {
            drawTooltip(graphics, mouseX, mouseY);
            if (hoveredPlayerName != null) {
                graphics.setTooltipForNextFrame(font, Component.literal(hoveredPlayerName), mouseX, mouseY);
            }
        }
        drawMenu(graphics, mouseX, mouseY);
    }
}

package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/**
 * BetterF3 19.0.1's debug screen, rebuilt for this client.
 *
 * <p>The layout is copied from the mod's own renderer: one flat column of lines on the left at
 * {@code x = 2}, one on the right ending at {@code width - 2}, both starting at {@code y = 2} with
 * nine pixels per line and no section titles. Every line gets the same {@code 0x6F505050} box,
 * each module keeps its own name and value colours, and the colon between them stays white. The
 * module order also follows the mod: Minecraft, FPS, Graphics, Coordinates, Chunks, Location,
 * Entities on the left; System and Targeted on the right.</p>
 *
 * <p>Lines the mod would leave empty are dropped, which is why the column changes height as you
 * look at a block or connect to a server. Options &gt; Mods &gt; BetterF3 switches the modules and
 * the mod's Space Modules setting.</p>
 */
public final class VBVBetterF3 {
    /** The colour BetterF3 gives the format's own characters, such as the colon. */
    private static final int TEXT = 0xFFE0E0E0;
    /** The mod's default line background. */
    private static final int BACKGROUND = 0x6F505050;
    private static final int LINE_HEIGHT = 9;
    private static final int MARGIN = 2;

    private static final int MINECRAFT_NAME = 0xFFA0522D;
    private static final int MINECRAFT_VALUE = 0xFF00AA00;
    private static final int FPS_HIGH = 0xFF55FF55;
    private static final int FPS_MEDIUM = 0xFFFFFF55;
    private static final int FPS_LOW = 0xFFFF5555;
    private static final int COORDS_NAME = 0xFFFF5555;
    private static final int COORD_X = 0xFFFF5555;
    private static final int COORD_Y = 0xFF55FF55;
    private static final int COORD_Z = 0xFF55FFFF;
    private static final int CHUNKS_NAME = 0xFF00AAFF;
    private static final int CHUNKS_VALUE = 0xFFFFFF55;
    private static final int LOCATION_NAME = 0xFF00AA00;
    private static final int LOCATION_VALUE = 0xFF55FFFF;
    private static final int ENTITY_NAME = 0xFFFF5555;
    private static final int ENTITY_VALUE = 0xFFFFFF55;
    private static final int GRAPHICS_NAME = 0xFFFFAA00;
    private static final int GRAPHICS_VALUE = 0xFF55FFFF;
    private static final int SYSTEM_NAME = 0xFFFFAA00;
    private static final int SYSTEM_VALUE = 0xFF55FFFF;
    private static final int TARGET_NAME = 0xFF00AAFF;
    private static final int TARGET_VALUE = 0xFFFFFF55;

    private static boolean showPerformance = true;
    private static boolean showWorld = true;
    private static boolean showPlayer = true;
    private static boolean showTarget = true;
    private static boolean showSystem = true;
    /** The mod's "Space Modules" option: one empty line between modules. */
    private static boolean spaceModules;

    private VBVBetterF3() {}

    public static void load(boolean performance, boolean world, boolean player, boolean target,
                            boolean system, boolean compactLayout) {
        showPerformance = performance;
        showWorld = world;
        showPlayer = player;
        showTarget = target;
        showSystem = system;
        spaceModules = compactLayout;
    }

    public static boolean showPerformance() { return showPerformance; }
    public static boolean showWorld() { return showWorld; }
    public static boolean showPlayer() { return showPlayer; }
    public static boolean showTarget() { return showTarget; }
    public static boolean showSystem() { return showSystem; }
    public static boolean isCompact() { return spaceModules; }

    public static void togglePerformance() { showPerformance = !showPerformance; }
    public static void toggleWorld() { showWorld = !showWorld; }
    public static void togglePlayer() { showPlayer = !showPlayer; }
    public static void toggleTarget() { showTarget = !showTarget; }
    public static void toggleSystem() { showSystem = !showSystem; }
    public static void toggleCompact() { spaceModules = !spaceModules; }

    /** One coloured run of characters inside a line. */
    private record Part(String text, int color) {}

    /** One whole line: the parts plus the width they add up to. */
    private static final class Line {
        final List<Part> parts;
        final int width;

        Line(List<Part> parts, int width) {
            this.parts = parts;
            this.width = width;
        }

        static Line blank() {
            return new Line(List.of(), 0);
        }
    }

    /** Builds one line while keeping the width in step with the parts. */
    private static final class Builder {
        private final List<Part> parts = new ArrayList<>();
        private int width;

        Builder add(Font font, String text, int color) {
            if (text == null || text.isEmpty()) {
                return this;
            }
            parts.add(new Part(text, color));
            width += font.width(text);
            return this;
        }

        Line build() {
            return new Line(java.util.Collections.unmodifiableList(new ArrayList<>(parts)), width);
        }
    }

    /** Draws the whole overlay; called from {@code VBVExtraFeatures.renderDebug}. */
    public static void render(GuiGraphicsExtractor graphics) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.level == null) {
            return;
        }
        Font font = mc.font;
        List<Line> left = new ArrayList<>();
        List<Line> right = new ArrayList<>();

        module(left, minecraftLine(font, mc));
        if (showPerformance) {
            module(left, fpsLines(font, mc));
            module(left, graphicsLines(font, mc));
        }
        if (showPlayer) {
            module(left, coordsLines(font, mc, player));
        }
        if (showWorld) {
            module(left, chunksLines(font, mc));
            module(left, locationLines(font, mc, player));
            module(left, entityLines(font, mc));
        }
        if (showSystem) {
            module(right, systemLines(font, mc));
        }
        if (showTarget) {
            module(right, targetLines(font, mc));
        }

        drawColumn(graphics, font, left, false);
        drawColumn(graphics, font, right, true);
    }

    /** Appends a module, with the mod's optional empty line after it. */
    private static void module(List<Line> output, List<Line> lines) {
        if (lines == null || lines.isEmpty()) {
            return;
        }
        output.addAll(lines);
        if (spaceModules) {
            output.add(Line.blank());
        }
    }

    private static Line labeled(Font font, String label, int labelColor, String value, int valueColor) {
        return new Builder()
            .add(font, label, labelColor)
            .add(font, ": ", TEXT)
            .add(font, value, valueColor)
            .build();
    }

    private static List<Line> minecraftLine(Font font, Minecraft mc) {
        String launched = mc.getLaunchedVersion();
        String value = "26.2 (" + launched + "/Eaglercraft)";
        Line line = new Builder()
            .add(font, "Minecraft ", MINECRAFT_NAME)
            .add(font, value, MINECRAFT_VALUE)
            .build();
        return List.of(line);
    }

    private static List<Line> fpsLines(Font font, Minecraft mc) {
        int fps = mc.getFps();
        int limit = mc.options.framerateLimit().get();
        String limitText = limit >= Options.UNLIMITED_FRAMERATE_CUTOFF ? "Unlimited" : Integer.toString(limit);
        String vsync = mc.options.enableVsync().get() ? " with V-Sync" : "";
        String value = (fps + " fps / " + limitText + " fps" + vsync).trim();
        int color = fps >= 60 ? FPS_HIGH : (fps >= 20 ? FPS_MEDIUM : FPS_LOW);
        return List.of(new Builder().add(font, value, color).build());
    }

    private static List<Line> graphicsLines(Font font, Minecraft mc) {
        List<Line> lines = new ArrayList<>();
        lines.add(labeled(font, "Render Distance", GRAPHICS_NAME,
            Integer.toString(mc.options.renderDistance().get()), GRAPHICS_VALUE));
        String graphics = mc.options.graphicsPreset().get().toString().toLowerCase(Locale.ROOT);
        lines.add(labeled(font, "Graphics", GRAPHICS_NAME, capitalize(graphics), GRAPHICS_VALUE));
        String clouds = switch (mc.options.cloudStatus().get()) {
            case OFF -> "Off";
            case FAST -> "Fast";
            default -> "Fancy";
        };
        lines.add(labeled(font, "Clouds", GRAPHICS_NAME, clouds, GRAPHICS_VALUE));
        lines.add(labeled(font, "Biome Blend Radius", GRAPHICS_NAME,
            Integer.toString(mc.options.biomeBlendRadius().get()), GRAPHICS_VALUE));
        return lines;
    }

    private static List<Line> coordsLines(Font font, Minecraft mc, LocalPlayer player) {
        Entity camera = mc.getCameraEntity() == null ? player : mc.getCameraEntity();
        BlockPos pos = camera.blockPosition();
        int multiplier = Math.max(1, Math.min(mc.getFps(), 20));
        Vec3 motion = camera.getDeltaMovement().scale(multiplier);
        List<Line> lines = new ArrayList<>();
        lines.add(coordsLine(font, "XYZ",
            String.format(Locale.ROOT, "%.3f", camera.getX()), COORD_X,
            String.format(Locale.ROOT, "%.5f", camera.getY()), COORD_Y,
            String.format(Locale.ROOT, "%.3f", camera.getZ()), COORD_Z));
        lines.add(coordsLine(font, "Block",
            Integer.toString(pos.getX()), COORD_X,
            Integer.toString(pos.getY()), COORD_Y,
            Integer.toString(pos.getZ()), COORD_Z));
        lines.add(coordsLine(font, "Chunk Relative",
            Integer.toString(pos.getX() & 15), COORD_X,
            Integer.toString(pos.getY() & 15), COORD_Y,
            Integer.toString(pos.getZ() & 15), COORD_Z));
        lines.add(coordsLine(font, "Chunk Coordinates",
            Integer.toString(pos.getX() >> 4), COORD_X,
            Integer.toString(pos.getY() >> 4), COORD_Y,
            Integer.toString(pos.getZ() >> 4), COORD_Z));
        lines.add(coordsLine(font, "Velocity",
            String.format(Locale.ROOT, "%.3f", motion.x), COORD_X,
            String.format(Locale.ROOT, "%.3f", motion.y), COORD_Y,
            String.format(Locale.ROOT, "%.3f", motion.z), COORD_Z));
        double length = motion.length();
        double horizontal = Math.sqrt(motion.x * motion.x + motion.z * motion.z);
        lines.add(labeled(font, "Absolute Velocity", COORDS_NAME,
            String.format(Locale.ROOT, "%.3f", length), COORDS_NAME));
        lines.add(labeled(font, "Horizontal Velocity", COORDS_NAME,
            String.format(Locale.ROOT, "%.3f", horizontal), COORDS_NAME));
        return lines;
    }

    /** The mod colours the three axis letters and their values, not the whole "XYZ" label. */
    private static Line coordsLine(Font font, String label, String x, int xColor,
                                   String y, int yColor, String z, int zColor) {
        Builder builder = new Builder();
        if (label.equals("XYZ")) {
            builder.add(font, "X", COORD_X).add(font, "Y", COORD_Y).add(font, "Z", COORD_Z);
        } else {
            builder.add(font, label, COORDS_NAME);
        }
        return builder
            .add(font, ": ", TEXT)
            .add(font, x, xColor)
            .add(font, "  ", TEXT)
            .add(font, y, yColor)
            .add(font, "  ", TEXT)
            .add(font, z, zColor)
            .build();
    }

    private static List<Line> chunksLines(Font font, Minecraft mc) {
        List<Line> lines = new ArrayList<>();
        lines.add(labeled(font, "Loaded Chunks", CHUNKS_NAME,
            Integer.toString(mc.level.getChunkSource().getLoadedChunksCount()), CHUNKS_VALUE));
        return lines;
    }

    private static List<Line> locationLines(Font font, Minecraft mc, LocalPlayer player) {
        BlockPos pos = player.blockPosition();
        int sky = mc.level.getBrightness(LightLayer.SKY, pos);
        int block = mc.level.getBrightness(LightLayer.BLOCK, pos);
        int total = mc.level.getChunkSource().getLightEngine().getRawBrightness(pos, 0);
        Direction facing = player.getDirection();
        float yaw = player.getYRot() % 360.0F;
        if (yaw >= 180.0F) {
            yaw -= 360.0F;
        } else if (yaw < -180.0F) {
            yaw += 360.0F;
        }
        List<Line> lines = new ArrayList<>();
        lines.add(labeled(font, "Dimension", LOCATION_NAME,
            mc.level.dimension().identifier().toString(), LOCATION_VALUE));
        lines.add(labeled(font, "Facing", LOCATION_NAME,
            facingName(facing) + " (" + facingHint(facing) + ")", LOCATION_VALUE));
        lines.add(labeled(font, "Rotation", LOCATION_NAME,
            String.format(Locale.ROOT, "Yaw: %.1f  Pitch: %.1f", yaw, player.getXRot()), LOCATION_VALUE));
        lines.add(labeled(font, "Light", LOCATION_NAME,
            "Total: " + total + "  Sky: " + sky + "  Block: " + block, LOCATION_VALUE));
        lines.add(labeled(font, "Highest Block", LOCATION_NAME,
            "MOTION_BLOCKING: " + mc.level.getHeight(Heightmap.Types.MOTION_BLOCKING, pos.getX(), pos.getZ())
                + "  WORLD_SURFACE: " + mc.level.getHeight(Heightmap.Types.WORLD_SURFACE, pos.getX(), pos.getZ()),
            LOCATION_VALUE));
        String biome = mc.level.getBiome(pos).unwrapKey()
            .map(key -> key.identifier().toString()).orElse("unknown");
        lines.add(labeled(font, "Biome", LOCATION_NAME, biome, LOCATION_VALUE));
        long clock = mc.level.getOverworldClockTime();
        lines.add(labeled(font, "Current Day Ticks", LOCATION_NAME, Long.toString(clock % 24000L), LOCATION_VALUE));
        lines.add(labeled(font, "Days Played", LOCATION_NAME, Long.toString(clock / 24000L), LOCATION_VALUE));
        return lines;
    }

    private static String facingName(Direction direction) {
        return direction.toString().toLowerCase(Locale.ROOT);
    }

    private static String facingHint(Direction direction) {
        return switch (direction) {
            case NORTH -> "Towards negative Z";
            case SOUTH -> "Towards positive Z";
            case WEST -> "Towards negative X";
            case EAST -> "Towards positive X";
            default -> "";
        };
    }

    private static List<Line> entityLines(Font font, Minecraft mc) {
        int entities = 0;
        for (Object ignored : mc.level.entitiesForRendering()) {
            entities++;
        }
        return List.of(labeled(font, "Entities", ENTITY_NAME, Integer.toString(entities), ENTITY_VALUE));
    }

    private static List<Line> systemLines(Font font, Minecraft mc) {
        List<Line> lines = new ArrayList<>();
        String time;
        try {
            String date = new java.util.Date().toString();
            time = date.length() >= 19 ? date.substring(11, 19) : date;
        } catch (Throwable ignored) {
            time = "unknown";
        }
        lines.add(labeled(font, "Current Time", SYSTEM_NAME, time, SYSTEM_VALUE));
        String javaVersion;
        try {
            javaVersion = System.getProperty("java.version", "browser");
        } catch (Throwable ignored) {
            javaVersion = "browser";
        }
        lines.add(labeled(font, "Java Version", SYSTEM_NAME, javaVersion, SYSTEM_VALUE));
        long usedMb = VBVMemory.usedMb();
        long maxMb = VBVMemory.maxMb();
        if (maxMb > 0L) {
            int percent = (int) Math.min(100L, usedMb * 100L / maxMb);
            String memory = String.format(Locale.ROOT, "% 2d%% %03d/%03d MB", percent, usedMb, maxMb);
            int color = percent >= 90 ? FPS_LOW : (percent >= 60 ? FPS_MEDIUM : FPS_HIGH);
            lines.add(labeled(font, "Memory Usage", SYSTEM_NAME, memory, color));
        } else {
            lines.add(labeled(font, "Memory Usage", SYSTEM_NAME, usedMb + " MB", SYSTEM_VALUE));
        }
        int cores;
        try {
            cores = Runtime.getRuntime().availableProcessors();
        } catch (Throwable ignored) {
            cores = 0;
        }
        lines.add(labeled(font, "CPU", SYSTEM_NAME, cores + " cores", SYSTEM_VALUE));
        lines.add(labeled(font, "Display", SYSTEM_NAME,
            mc.getWindow().getWidth() + " x " + mc.getWindow().getHeight(), SYSTEM_VALUE));
        return lines;
    }

    /** The mod lists the targeted block, its ID and its states, then the targeted entity. */
    private static List<Line> targetLines(Font font, Minecraft mc) {
        List<Line> lines = new ArrayList<>();
        if (mc.hitResult instanceof BlockHitResult hit && hit.getType() == HitResult.Type.BLOCK) {
            BlockPos pos = hit.getBlockPos();
            BlockState state = mc.level.getBlockState(pos);
            lines.add(labeled(font, "Targeted Block", TARGET_NAME,
                pos.getX() + ", " + pos.getY() + ", " + pos.getZ(), TARGET_VALUE));
            net.minecraft.resources.Identifier blockId = net.minecraft.core.registries.BuiltInRegistries.BLOCK
                .getKey(state.getBlock());
            lines.add(labeled(font, "Block ID", TARGET_NAME,
                blockId == null ? state.getBlock().getName().getString() : blockId.toString(), TARGET_VALUE));
        }
        Entity entity = mc.crosshairPickEntity;
        if (entity != null) {
            net.minecraft.resources.Identifier entityId = net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE
                .getKey(entity.getType());
            lines.add(labeled(font, "Targeted Entity", TARGET_NAME,
                entityId == null ? entity.getType().getDescription().getString() : entityId.toString(), TARGET_VALUE));
        }
        return lines;
    }

    private static String capitalize(String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        return Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }

    /** Draws one column of lines with the mod's per-line box and spacing. */
    private static void drawColumn(GuiGraphicsExtractor graphics, Font font, List<Line> lines, boolean right) {
        int y = MARGIN;
        int guiWidth = graphics.guiWidth();
        int bottom = graphics.guiHeight() - MARGIN;
        for (Line line : lines) {
            if (y + LINE_HEIGHT > bottom) {
                return;
            }
            if (line.width > 0) {
                int x = right ? guiWidth - MARGIN - line.width : MARGIN;
                graphics.fill(x - 1, y - 1, x + line.width + 1, y + LINE_HEIGHT - 1, BACKGROUND);
                int cursor = x;
                for (Part part : line.parts) {
                    graphics.text(font, part.text(), cursor, y, part.color(), true);
                    cursor += font.width(part.text());
                }
            }
            y += LINE_HEIGHT;
        }
    }
}

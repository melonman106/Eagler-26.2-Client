package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.world.entity.player.PlayerSkin;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

/**
 * Jade's default overlay, rebuilt natively.
 *
 * <p>Jade's dark theme is a rounded nine-slice panel that is drawn nine pixels outside the
 * content box, with five, four, five, four padding inside it. The header is the block or entity
 * icon next to the name, the mod name follows in blue italics, and the content lines are grey.
 * The item icon, the 16 px header and the colours below are copied from Jade 26.2.11 (dark
 * theme, icon mode TOP, shadowed title).</p>
 *
 * <p>The text is rebuilt when the target changes and four times a second otherwise: name
 * lookups, String.format and the block-hardness query are slow in the browser build.</p>
 */
public final class VBVJadeHud {
    public static boolean enabled = true, showCoordinates = true, showEntityHealth = true,
        showBlockHardness = true, showTargetName = true, showModName = true;
    public static int offsetX = 0, offsetY = 0;

    /** Size of the last panel, so the HUD editor can outline the real overlay. */
    static int lastWidth = 150, lastHeight = 56;

    private static final Identifier PANEL = Identifier.parse("vbvclient:textures/gui/jade_tooltip.png");
    private static final int PANEL_TEX = 100;
    private static final int PANEL_BORDER = 10;
    /** Jade draws the tooltip sprite nine pixels outside the content box. */
    private static final int INFLATE = 9;
    private static final int PADDING = 3;
    private static final int LINE = 10;
    private static final int TITLE_COLOR = 0xFFFFFFFF;
    private static final int TEXT_COLOR = 0xFFA0A0A0;
    private static final int MOD_COLOR = 0xFF5555FF;
    private static final int HEALTH_COLOR = 0xFFFF5555;

    private static Object cachedKey;
    private static String title;
    private static Component modText;
    private static final List<String> lines = new ArrayList<>();
    private static ItemStack icon;
    private static PlayerSkin headSkin;
    private static boolean firstLineIsHealth;
    private static long cachedAt;

    private VBVJadeHud() {
    }

    public static void loadSettings(boolean active, boolean coordinates, boolean health,
                                    boolean hardness, boolean name, boolean mod, int x, int y) {
        enabled = active;
        showCoordinates = coordinates;
        showEntityHealth = health;
        showBlockHardness = hardness;
        showTargetName = name;
        showModName = mod;
        offsetX = x;
        offsetY = y;
    }

    public static void render(GuiGraphicsExtractor graphics) {
        if (!enabled) {
            return;
        }
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.level == null) {
            return;
        }
        Object key = null;
        BlockPos blockPos = null;
        if (minecraft.crosshairPickEntity != null && minecraft.crosshairPickEntity.isAlive()) {
            key = minecraft.crosshairPickEntity;
        } else if (minecraft.hitResult instanceof BlockHitResult hit
            && hit.getType() == HitResult.Type.BLOCK) {
            blockPos = hit.getBlockPos();
            key = blockPos;
        }
        if (key == null) {
            cachedKey = null;
            return;
        }
        long now = System.currentTimeMillis();
        if (cachedKey == null || !key.equals(cachedKey) || now - cachedAt > 250L || now < cachedAt) {
            cachedKey = key;
            cachedAt = now;
            rebuild(minecraft, key, blockPos);
        }
        if (title == null && modText == null && lines.isEmpty()) {
            return;
        }
        draw(graphics, minecraft.font);
    }

    private static void rebuild(Minecraft minecraft, Object key, BlockPos blockPos) {
        title = null;
        modText = null;
        lines.clear();
        icon = null;
        headSkin = null;
        firstLineIsHealth = false;
        String namespace = "minecraft";
        String name;
        BlockPos position;
        if (key instanceof Entity entity) {
            name = entity.getName().getString();
            if (BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()) != null) {
                namespace = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).getNamespace();
            }
            ItemStack picked = entity.getPickResult();
            icon = picked == null || picked.isEmpty() ? null : picked;
            if (entity instanceof AbstractClientPlayer player) {
                // Jade's player head provider: the real face instead of a spawn egg.
                headSkin = player.getSkin();
                icon = null;
            }
            position = entity.blockPosition();
            if (showEntityHealth && entity instanceof LivingEntity living) {
                lines.add("Health: " + number(living.getHealth()) + "/" + number(living.getMaxHealth()));
                firstLineIsHealth = true;
            }
        } else {
            BlockState state = minecraft.level.getBlockState(blockPos);
            name = state.getBlock().getName().getString();
            if (BuiltInRegistries.BLOCK.getKey(state.getBlock()) != null) {
                namespace = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getNamespace();
            }
            if (state.getBlock().asItem() != Items.AIR) {
                icon = new ItemStack(state.getBlock());
            }
            position = blockPos;
            if (showBlockHardness) {
                float hardness = state.getDestroySpeed(minecraft.level, blockPos);
                lines.add(hardness < 0.0F
                    ? "Unbreakable"
                    : "Hardness: " + String.format(Locale.ROOT, "%.1f", hardness));
            }
        }
        if (showTargetName && name != null && !name.isEmpty()) {
            title = name;
        }
        if (showModName) {
            String mod = modName(namespace);
            if (!mod.isEmpty()) {
                modText = Component.literal(mod).withStyle(ChatFormatting.BLUE, ChatFormatting.ITALIC);
            }
        }
        if (showCoordinates) {
            lines.add("XYZ: " + position.getX() + ", " + position.getY() + ", " + position.getZ());
        }
    }

    private static String modName(String namespace) {
        if (namespace == null || namespace.isEmpty() || "minecraft".equals(namespace)) {
            return "Minecraft";
        }
        if ("vbvclient".equals(namespace)) {
            return "VBV Client";
        }
        String[] words = namespace.split("_");
        StringBuilder builder = new StringBuilder(namespace.length());
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (builder.length() > 0) {
                builder.append(' ');
            }
            builder.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return builder.toString();
    }

    private static String number(float value) {
        return value == Math.round(value)
            ? Integer.toString(Math.round(value))
            : String.format(Locale.ROOT, "%.1f", value);
    }

    private static void draw(GuiGraphicsExtractor graphics, Font font) {
        int textWidth = title == null ? 0 : font.width(title);
        if (modText != null) {
            textWidth = Math.max(textWidth, font.width(modText));
        }
        for (String line : lines) {
            textWidth = Math.max(textWidth, font.width(line));
        }
        int visible = (title == null ? 0 : 1) + (modText == null ? 0 : 1) + lines.size();
        if (visible == 0) {
            return;
        }
        boolean hasIcon = (icon != null && !icon.isEmpty()) || headSkin != null;
        int textHeight = visible * LINE - 1;
        int contentWidth = PADDING * 2 + (hasIcon ? 19 : 0) + textWidth;
        int contentHeight = PADDING * 2 + Math.max(16, textHeight);
        int panelWidth = contentWidth + INFLATE * 2;
        int panelHeight = contentHeight + INFLATE * 2;
        int left = (graphics.guiWidth() - panelWidth) / 2 + offsetX;
        int top = 8 + offsetY;
        left = Math.max(2, Math.min(graphics.guiWidth() - panelWidth - 2, left));
        top = Math.max(2, top);
        lastWidth = panelWidth;
        lastHeight = panelHeight;

        drawPanel(graphics, left, top, panelWidth, panelHeight);
        int contentLeft = left + INFLATE;
        int contentTop = top + INFLATE;
        if (icon != null && !icon.isEmpty()) {
            graphics.item(icon, contentLeft + PADDING, contentTop + PADDING);
        } else if (headSkin != null) {
            PlayerFaceExtractor.extractRenderState(graphics, headSkin,
                contentLeft + PADDING, contentTop + PADDING, 16);
        }
        int textX = contentLeft + PADDING + (hasIcon ? 19 : 0);
        int textY = contentTop + PADDING + Math.max(0, (16 - textHeight) / 2);
        if (title != null) {
            graphics.text(font, title, textX, textY, TITLE_COLOR, true);
            textY += LINE;
        }
        for (int i = 0; i < lines.size(); i++) {
            int color = i == 0 && firstLineIsHealth ? HEALTH_COLOR : TEXT_COLOR;
            graphics.text(font, lines.get(i), textX, textY, color, true);
            textY += LINE;
        }
        // Jade's mod name provider runs last, so the blue italic name sits at the bottom.
        if (modText != null) {
            graphics.text(font, modText, textX, textY, MOD_COLOR, true);
        }
    }

    /** Nine-slice of Jade's 100x100 dark tooltip background, border ten. */
    private static void drawPanel(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
        if (w < PANEL_BORDER * 2 || h < PANEL_BORDER * 2) {
            graphics.fill(x, y, x + w, y + h, 0xFF131313);
            return;
        }
        int b = PANEL_BORDER;
        int t = PANEL_TEX;
        int inner = t - 2 * b;
        // Corners are 1:1; the edges stretch the inner 80 px strip, not the whole sprite.
        blit(graphics, x, y, 0, 0, b, b, b, b);
        blit(graphics, x + w - b, y, t - b, 0, b, b, b, b);
        blit(graphics, x, y + h - b, 0, t - b, b, b, b, b);
        blit(graphics, x + w - b, y + h - b, t - b, t - b, b, b, b, b);
        blit(graphics, x + b, y, b, 0, w - 2 * b, b, inner, b);
        blit(graphics, x + b, y + h - b, b, t - b, w - 2 * b, b, inner, b);
        blit(graphics, x, y + b, 0, b, b, h - 2 * b, b, inner);
        blit(graphics, x + w - b, y + b, t - b, b, b, h - 2 * b, b, inner);
        blit(graphics, x + b, y + b, b, b, w - 2 * b, h - 2 * b, inner, inner);
    }

    private static void blit(GuiGraphicsExtractor graphics, int x, int y, int u, int v,
                             int destWidth, int destHeight, int sourceWidth, int sourceHeight) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, PANEL, x, y, (float) u, (float) v,
            destWidth, destHeight, sourceWidth, sourceHeight, PANEL_TEX, PANEL_TEX, -1);
    }
}

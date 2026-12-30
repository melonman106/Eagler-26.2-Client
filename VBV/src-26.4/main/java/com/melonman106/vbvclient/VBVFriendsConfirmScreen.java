package com.melonman106.vbvclient;

import java.util.function.Consumer;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.FocusableTextWidget;
import net.minecraft.client.gui.layouts.LayoutElement;
import net.minecraft.client.gui.layouts.LinearLayout;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Confirm screen in the official 26.4 friends-list style: the vanilla confirm layout on top of the
 * {@code friends/background_dark} panel. Used before removing a friend and before signing out.
 */
public final class VBVFriendsConfirmScreen extends ConfirmScreen {
    private static final Identifier BACKGROUND_SPRITE = Identifier.withDefaultNamespace("friends/background_dark");
    private static final Component USAGE_FOCUSED = Component.translatable("narration.link.usage.focused");
    private static final Component USAGE_HOVERED = Component.translatable("narration.link.usage.hovered");
    private static final int PANEL_PADDING = 10;
    private static final int BG_BORDER_WIDTH = 8;

    private final Consumer<Boolean> after;

    public VBVFriendsConfirmScreen(String title, String message, String yesLabel, Consumer<Boolean> after) {
        super(result -> { }, Component.literal(title), Component.literal(message),
            Component.literal(yesLabel), Component.literal("Cancel"));
        this.after = after;
    }

    @Override
    protected void addButtons(LinearLayout buttonLayout) {
        this.yesButton = buttonLayout.addChild(Button.builder(this.yesButtonComponent, b -> this.after.accept(true)).build());
        this.noButton = buttonLayout.addChild(Button.builder(this.noButtonComponent, b -> this.after.accept(false)).build());
    }

    @Override
    protected LayoutElement addMessage() {
        LinearLayout content = LinearLayout.vertical();
        content.defaultCellSetting().alignHorizontallyCenter().alignVerticallyMiddle().padding(10, 5, 10, 5);
        FocusableTextWidget focusable = FocusableTextWidget.builder(this.message, this.font)
            .maxWidth(this.width - 180)
            .alwaysShowBorder(false)
            .backgroundFill(FocusableTextWidget.BackgroundFill.NEVER)
            .build();
        focusable.setMaxRows(15);
        focusable.setNarrateMessage(false);
        focusable.setUsageNarration(USAGE_FOCUSED, USAGE_HOVERED);
        content.addChild(focusable);
        return content;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (this.hasPressedEscape(event)) {
            this.after.accept(false);
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics) {
        super.extractBackground(graphics);
        graphics.blitSprite(
            GuiPipeline.TEXTURED,
            BACKGROUND_SPRITE,
            this.layout.getX() - PANEL_PADDING - BG_BORDER_WIDTH,
            this.layout.getY() - PANEL_PADDING - BG_BORDER_WIDTH,
            this.layout.getWidth() + PANEL_PADDING * 2 + BG_BORDER_WIDTH * 2 + 1,
            this.layout.getHeight() + PANEL_PADDING * 2 + BG_BORDER_WIDTH * 2 + 1
        );
    }
}

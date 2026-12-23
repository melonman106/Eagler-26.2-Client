package com.melonman106.vbvclient;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
/** Native configuration pages for VBV's client-side feature ports. */
public final class VBVFeatureConfigScreen extends Screen {
    private final Screen parent;
    private final String modId;
    /** A setting row: a name, its current value (null for a link row), the action and whether it saves. */
    private record Entry(String label, Supplier<String> value, Runnable action, boolean save) {}
    private final List<Entry> entries = new ArrayList<>();
    /** Card rectangles, filled by {@link #layoutEntries()} and drawn behind the rows. */
    private final List<int[]> panels = new ArrayList<>();
    private int noteY;
    public VBVFeatureConfigScreen(Screen parent, String modId, String title) {
        super(Component.literal(title + " Config")); this.parent = parent; this.modId = modId;
    }
    @Override protected void init() {
        super.init();
        entries.clear();
        panels.clear();
        if ("visuality".equals(modId)) {
            option("Water circles", () -> onOff(VBVVisuality.waterEnabled), () -> VBVVisuality.waterEnabled = !VBVVisuality.waterEnabled);
            option("Coloured water circles", () -> onOff(VBVVisuality.waterColored), () -> VBVVisuality.waterColored = !VBVVisuality.waterColored);
            option("Water circle density", () -> String.valueOf(VBVVisuality.waterDensity), () -> VBVVisuality.waterDensity = VBVVisuality.waterDensity >= 20 ? 1 : VBVVisuality.waterDensity + 1);
            option("Water circle radius", () -> VBVVisuality.waterRadius + " blocks", () -> VBVVisuality.waterRadius = VBVVisuality.waterRadius >= 32 ? 4 : VBVVisuality.waterRadius + 4);
            option("Slime blobs", () -> onOff(VBVVisuality.slimeEnabled), () -> VBVVisuality.slimeEnabled = !VBVVisuality.slimeEnabled);
            option("Charged creeper bolts", () -> onOff(VBVVisuality.chargeEnabled), () -> VBVVisuality.chargeEnabled = !VBVVisuality.chargeEnabled);
            option("Block sparkles", () -> onOff(VBVVisuality.sparkleEnabled), () -> VBVVisuality.sparkleEnabled = !VBVVisuality.sparkleEnabled);
            option("Shiny armour sparkles", () -> onOff(VBVVisuality.shinyArmorEnabled), () -> VBVVisuality.shinyArmorEnabled = !VBVVisuality.shinyArmorEnabled);
            option("Shiny block sparkles", () -> onOff(VBVVisuality.shinyBlocksEnabled), () -> VBVVisuality.shinyBlocksEnabled = !VBVVisuality.shinyBlocksEnabled);
            option("Soul particles", () -> onOff(VBVVisuality.soulEnabled), () -> VBVVisuality.soulEnabled = !VBVVisuality.soulEnabled);
            option("Hit particles", () -> onOff(VBVVisuality.hitEnabled), () -> VBVVisuality.hitEnabled = !VBVVisuality.hitEnabled);
        } else if ("gamma-utils".equals(modId)) {
            option("Gamma feature", () -> onOff(VBVExtraFeatures.isGammaFeatureEnabled()), VBVExtraFeatures::toggleGammaFeature);
            option("Brightness", () -> String.valueOf((int) VBVExtraFeatures.gammaLevel()), VBVExtraFeatures::cycleGammaLevel);
            option("Status message", () -> onOff(VBVExtraFeatures.isGammaStatusEnabled()), VBVExtraFeatures::toggleGammaStatus);
        } else if ("zoomify".equals(modId)) {
            option("Zoom", () -> onOff(VBVExtraFeatures.isZoomEnabled()), VBVExtraFeatures::toggleZoomEnabled);
            option("Field of view", () -> String.valueOf(VBVExtraFeatures.zoomFov()), VBVExtraFeatures::cycleZoomFov);
            option("Mode", () -> VBVExtraFeatures.isZoomToggleMode() ? "Toggle" : "Hold", VBVExtraFeatures::toggleZoomMode);
        } else if ("betterf3".equals(modId)) {
            option("BetterF3", () -> onOff(VBVExtraFeatures.isBetterF3Enabled()), VBVExtraFeatures::toggleBetterF3Enabled);
            option("Debug overlay", () -> onOff(VBVExtraFeatures.isDebugHudEnabled()), VBVExtraFeatures::toggleDebugHud);
            option("Performance section", () -> onOff(VBVExtraFeatures.debugShowPerformance()), VBVExtraFeatures::toggleDebugShowPerformance);
            option("World section", () -> onOff(VBVExtraFeatures.debugShowWorld()), VBVExtraFeatures::toggleDebugShowWorld);
            option("Player section", () -> onOff(VBVExtraFeatures.debugShowPlayer()), VBVExtraFeatures::toggleDebugShowPlayer);
            option("Target section", () -> onOff(VBVExtraFeatures.debugShowTarget()), VBVExtraFeatures::toggleDebugShowTarget);
            option("System section", () -> onOff(VBVExtraFeatures.debugShowSystem()), VBVExtraFeatures::toggleDebugShowSystem);
            option("Compact spacing", () -> onOff(VBVExtraFeatures.debugCompact()), VBVExtraFeatures::toggleDebugCompact);
        } else if ("mouse-tweaks".equals(modId)) {
            option("Right-drag tweak", () -> oneZero(VBVMouseTweaks.isRmbTweakEnabled()), () -> VBVMouseTweaks.setRmbTweakEnabled(!VBVMouseTweaks.isRmbTweakEnabled()));
            option("Left-drag with item", () -> oneZero(VBVMouseTweaks.isLmbTweakWithItemEnabled()), () -> VBVMouseTweaks.setLmbTweakWithItemEnabled(!VBVMouseTweaks.isLmbTweakWithItemEnabled()));
            option("Left-drag empty hand", () -> oneZero(VBVMouseTweaks.isLmbTweakWithoutItemEnabled()), () -> VBVMouseTweaks.setLmbTweakWithoutItemEnabled(!VBVMouseTweaks.isLmbTweakWithoutItemEnabled()));
            option("Wheel tweak", () -> oneZero(VBVMouseTweaks.isWheelTweakEnabled()), () -> VBVMouseTweaks.setWheelTweakEnabled(!VBVMouseTweaks.isWheelTweakEnabled()));
            option("Wheel search order", VBVFeatureConfigScreen::searchOrderName, VBVMouseTweaks::cycleWheelSearchOrder);
            option("Wheel scroll direction", VBVFeatureConfigScreen::scrollDirectionName, VBVMouseTweaks::cycleWheelScrollDirection);
        } else if ("vbv-minimap".equals(modId)) {
            option("Minimap", () -> onOff(VBVMiniMap.enabled), () -> VBVMiniMap.enabled = !VBVMiniMap.enabled);
            option("Map size", () -> VBVMiniMap.size + " px", VBVMiniMap::cycleSize);
            option("Scan radius", () -> VBVMiniMap.scanRadius + " chunks", VBVMiniMap::cycleScanRadius);
            option("Frame", () -> onOff(VBVMiniMap.showFrame), () -> VBVMiniMap.showFrame = !VBVMiniMap.showFrame);
            option("Player marker", () -> onOff(VBVMiniMap.showPlayerMarker), () -> VBVMiniMap.showPlayerMarker = !VBVMiniMap.showPlayerMarker);
            option("North indicator", () -> onOff(VBVMiniMap.showNorth), () -> VBVMiniMap.showNorth = !VBVMiniMap.showNorth);
        } else if ("betteradvancements".equals(modId)) {
            option("Better Advancements", () -> onOff(VBVAdvancements.enabled), () -> VBVAdvancements.enabled = !VBVAdvancements.enabled);
            option("Requirement details", () -> onOff(VBVAdvancements.showCriteria), () -> VBVAdvancements.showCriteria = !VBVAdvancements.showCriteria);
            option("Requirements on Shift only", () -> onOff(VBVAdvancements.criteriaOnShift), () -> VBVAdvancements.criteriaOnShift = !VBVAdvancements.criteriaOnShift);
            option("Sort tabs A-Z", () -> onOff(VBVAdvancements.alphabetical), () -> {
                VBVAdvancements.alphabetical = !VBVAdvancements.alphabetical;
                // Tabs sort themselves when the screen opens; this only affects the next open.
            });
        } else if ("enchdesc".equals(modId)) {
            option("Enchantment descriptions", () -> onOff(VBVEnchantDescriptions.enabled), () -> VBVEnchantDescriptions.enabled = !VBVEnchantDescriptions.enabled);
            option("Only on enchanted books", () -> onOff(VBVEnchantDescriptions.onlyOnBooks), () -> VBVEnchantDescriptions.onlyOnBooks = !VBVEnchantDescriptions.onlyOnBooks);
            option("Only in enchanting table", () -> onOff(VBVEnchantDescriptions.onlyInEnchantingTable), () -> VBVEnchantDescriptions.onlyInEnchantingTable = !VBVEnchantDescriptions.onlyInEnchantingTable);
            option("Require Shift", () -> onOff(VBVEnchantDescriptions.requireShift), () -> VBVEnchantDescriptions.requireShift = !VBVEnchantDescriptions.requireShift);
            option("Show key hint", () -> onOff(VBVEnchantDescriptions.showHint), () -> VBVEnchantDescriptions.showHint = !VBVEnchantDescriptions.showHint);
        } else if ("jade".equals(modId)) {
            option("Jade overlay", () -> onOff(VBVJadeHud.enabled), () -> VBVJadeHud.enabled = !VBVJadeHud.enabled);
            option("Show coordinates", () -> onOff(VBVJadeHud.showCoordinates), () -> VBVJadeHud.showCoordinates = !VBVJadeHud.showCoordinates);
            option("Entity health", () -> onOff(VBVJadeHud.showEntityHealth), () -> VBVJadeHud.showEntityHealth = !VBVJadeHud.showEntityHealth);
            option("Block hardness", () -> onOff(VBVJadeHud.showBlockHardness), () -> VBVJadeHud.showBlockHardness = !VBVJadeHud.showBlockHardness);
            option("Target name", () -> onOff(VBVJadeHud.showTargetName), () -> VBVJadeHud.showTargetName = !VBVJadeHud.showTargetName);
            option("Mod name", () -> onOff(VBVJadeHud.showModName), () -> VBVJadeHud.showModName = !VBVJadeHud.showModName);
            link("Edit Jade position", () -> VBVNav.open(new VBVHudEditorScreen(this, 0)));
        } else if ("shulkerboxtooltip".equals(modId)) {
            option("Shulker preview", () -> onOff(VBVShulkerViewer.enabled), VBVShulkerViewer::toggle);
        } else if ("vbv-potion-hud".equals(modId)) {
            option("Potion HUD", () -> onOff(VBVPotionHud.enabled), () -> VBVPotionHud.enabled = !VBVPotionHud.enabled);
            option("Remaining time", () -> onOff(VBVPotionHud.showTimer), () -> VBVPotionHud.showTimer = !VBVPotionHud.showTimer);
            option("Amplifier", () -> onOff(VBVPotionHud.showAmplifier), () -> VBVPotionHud.showAmplifier = !VBVPotionHud.showAmplifier);
            option("Compact rows", () -> onOff(VBVPotionHud.compact), () -> VBVPotionHud.compact = !VBVPotionHud.compact);
            link("Edit position", () -> VBVNav.open(new VBVHudEditorScreen(this, 3)));
        } else if ("vbv-inventory-sorter".equals(modId)) {
            option("Inventory Sorter", () -> onOff(VBVInventorySorter.enabled), () -> VBVInventorySorter.enabled = !VBVInventorySorter.enabled);
            link("Rebind the sort key", () -> VBVNav.open(new VBVKeybindConfigScreen(this)));
        } else if ("chatheads".equals(modId)) {
            option("Chat heads", () -> onOff(VBVChatHeads.enabled), () -> VBVChatHeads.enabled = !VBVChatHeads.enabled);
        } else if ("shieldfixes".equals(modId)) {
            option("Shield fixes", () -> onOff(VBVShieldFixes.enabled), () -> VBVShieldFixes.enabled = !VBVShieldFixes.enabled);
            option("Factor delay", () -> onOff(VBVShieldFixes.factorDelay), () -> VBVShieldFixes.factorDelay = !VBVShieldFixes.factorDelay);
        } else if ("shieldstatus".equals(modId)) {
            option("Interpolate colors", () -> onOff(VBVShieldStatus.colorInterpolation), () -> VBVShieldStatus.colorInterpolation = !VBVShieldStatus.colorInterpolation);
            option("Grayscale texture", () -> onOff(VBVShieldStatus.grayscaleTexture), () -> VBVShieldStatus.grayscaleTexture = !VBVShieldStatus.grayscaleTexture);
            option("Shown players", VBVShieldStatus::shownPlayersName, VBVShieldStatus::cycleShownPlayers);
            option("Enabled tint", () -> onOff(VBVShieldStatus.customEnabledShieldColor), () -> VBVShieldStatus.customEnabledShieldColor = !VBVShieldStatus.customEnabledShieldColor);
            option("Enabled color", VBVShieldStatus::enabledColorName, VBVShieldStatus::cycleEnabledColor);
            option("Disabled tint", () -> onOff(VBVShieldStatus.customDisabledShieldColor), () -> VBVShieldStatus.customDisabledShieldColor = !VBVShieldStatus.customDisabledShieldColor);
            option("Disabled color", VBVShieldStatus::disabledColorName, VBVShieldStatus::cycleDisabledColor);
            option("Rising tint", () -> onOff(VBVShieldStatus.customRisingShieldColor), () -> VBVShieldStatus.customRisingShieldColor = !VBVShieldStatus.customRisingShieldColor);
            option("Rising color", VBVShieldStatus::risingColorName, VBVShieldStatus::cycleRisingColor);
            option("Active tint", () -> onOff(VBVShieldStatus.customUsingShieldColor), () -> VBVShieldStatus.customUsingShieldColor = !VBVShieldStatus.customUsingShieldColor);
            option("Active color", VBVShieldStatus::usingColorName, VBVShieldStatus::cycleUsingColor);
        } else if ("statuseffecttimer".equals(modId)) {
            option("Status effect timer", () -> onOff(VBVStatusEffectTimer.enabled), () -> VBVStatusEffectTimer.enabled = !VBVStatusEffectTimer.enabled);
        }
        layoutEntries();
        int doneH = height < 220 ? 18 : 20;
        addRenderableWidget(Button.builder(Component.literal("Done"), button -> VBVNav.open(parent))
            .bounds(width / 2 - 60, height - doneH - 8, 120, doneH).build());
    }
    private void option(String label, Supplier<String> value, Runnable action) {
        entries.add(new Entry(label, value, action, true));
    }
    private void link(String label, Runnable action) {
        entries.add(new Entry(label, null, action, false));
    }
    /** Lays the rows out on a card that fits the current GUI height, switching to two cards when needed. */
    private void layoutEntries() {
        int n = entries.size();
        int doneH = height < 220 ? 18 : 20;
        int doneY = height - doneH - 8;
        noteY = doneY - font.lineHeight - 4;
        if (n == 0) return;
        int top = 42;
        int available = Math.max(18, noteY - 10 - top);
        // A tall list needs two cards; a wide GUI gets two cards anyway so the page is not a thin strip.
        boolean twoColumns = (n * 20 > available || (width >= 620 && n > 4)) && width >= 300 && n > 1;
        int perColumn = twoColumns ? (n + 1) / 2 : n;
        int rowH = Math.max(14, Math.min(24, available / perColumn));
        int buttonH = Math.min(20, rowH - 2);
        int colW = twoColumns ? Math.min(250, (width - 24) / 2) : Math.min(300, width - 24);
        int totalW = twoColumns ? colW * 2 + 8 : colW;
        int left = width / 2 - totalW / 2;
        int[] columnRows = new int[twoColumns ? 2 : 1];
        for (int i = 0; i < n; i++) {
            Entry entry = entries.get(i);
            int col = twoColumns ? i / perColumn : 0;
            int row = twoColumns ? i % perColumn : i;
            columnRows[col] = Math.max(columnRows[col], row + 1);
            int x = left + col * (colW + 8);
            int y = top + row * rowH;
            addRenderableWidget(new VBVUi.OptionButton(x, y, colW, buttonH,
                entry::label,
                entry.value(),
                button -> {
                    entry.action().run();
                    if (entry.save()) VBVConfigStore.saveAll();
                }));
        }
        for (int col = 0; col < columnRows.length; col++) {
            panels.add(new int[] {left + col * (colW + 8) - 5, top - 6, colW + 10, columnRows[col] * rowH + 12});
        }
    }
    private static String searchOrderName() {
        return VBVMouseTweaks.getWheelSearchOrder() == VBVMouseTweakRules.ORDER_FIRST_TO_LAST
            ? "First to last" : "Last to first";
    }
    private static String scrollDirectionName() {
        return switch (VBVMouseTweaks.getWheelScrollDirection()) {
            case VBVMouseTweakRules.SCROLL_INVERTED -> "Inverted";
            case VBVMouseTweakRules.SCROLL_POSITION_AWARE -> "By position";
            default -> "Default";
        };
    }
    private static String onOff(boolean value) { return value ? "ON" : "OFF"; }
    private static String oneZero(boolean value) { return value ? "1" : "0"; }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        for (int[] panel : panels) {
            VBVUi.panel(graphics, panel[0], panel[1], panel[2], panel[3]);
        }
        super.extractRenderState(graphics);
        String heading = title.getString();
        graphics.text(font, heading, width / 2 - font.width(heading) / 2, 14, VBVUi.TEXT, true);
        String note = "Changes apply immediately.";
        graphics.text(font, note, width / 2 - font.width(note) / 2, noteY, VBVUi.TEXT_DIM, true);
    }
}

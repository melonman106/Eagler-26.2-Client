package com.melonman106.vbvclient;

import com.melonman106.vbvclient.mods.ModAssets;
import com.melonman106.vbvclient.mods.ModBootstrap;
import com.melonman106.vbvclient.mods.ModPackage;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.textures.GpuTexture;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

/** Native Mod Menu-style browser for the Eagler client mods. */
public final class VBVModsScreen extends Screen {
    private static final int RIGHT_PANE_Y = 48;
    private static final int LIST_TOP = 67;
    private static final int ROW_HEIGHT = 40;
    private static final int ICON = 32;
    private static final int DESC_TOP = RIGHT_PANE_Y + ICON + 10;
    private static final Identifier SCROLLER = Identifier.withDefaultNamespace("widget/scroller");
    private static final Identifier SCROLLER_BACKGROUND = Identifier.withDefaultNamespace("widget/scroller_background");
    /** The config knob icon from the pack icons, shown on the Config button instead of its old text. */
    private static final Identifier CONFIG_ICON = Identifier.parse("vbvclient:textures/mods/mod-configuration.png");
    /** The brightened config knob drawn while the Config button is hovered. */
    private static final Identifier CONFIG_ICON_HOVER = Identifier.parse("vbvclient:textures/mods/mod-configuration-hover.png");
    /** The crossed-out icon on the square button that turns the selected mod on or off. */
    private static final Identifier DISABLE_ICON = Identifier.parse("vbvclient:textures/mods/mod-disabled.png");
    private final Screen parent;
    private final List<VBVModInfo> all = new ArrayList<>();
    private final List<VBVModInfo> shown = new ArrayList<>();
    /** Ids of the entries that come from imported mods (they have no built-in settings screen). */
    private final Set<String> importedIds = new HashSet<>();
    private VBVModInfo selected;
    private String searchText = "";
    private boolean ascending = true;
    private boolean filtersShown = true;
    private int listScroll = 0;
    private int descScroll = 0;
    private final List<String> descLines = new ArrayList<>();
    private final List<Integer> descColors = new ArrayList<>();
    private EditBox searchBox;
    private Button sortButton;
    private Button configButton;
    private Button disableButton;
    private Button favoriteButton;
    /** Whether the selected mod has a config page, so Config stays visible (greyed out) while it is off. */
    private boolean selectedConfigurable;
    private final Set<String> favorites = new HashSet<>();
    private String rememberedId = "";
    private int paneWidth;
    private int rightPaneX;
    private int searchBoxX;
    private int filtersX;
    /** True once the Mods key is up, so the next press closes the menu instead of its own release. */
    private boolean closeArmed;

    public VBVModsScreen(Screen parent) {
        super(Component.literal("Mods"));
        this.parent = parent;
        VBVClient.init();
        this.all.addAll(VBVClient.getMods());
        addImportedMods();
    }

    /** Imported mods that were loaded at start-up are listed beside the built-in ones; they are managed on their own screen. */
    private void addImportedMods() {
        Set<String> taken = new HashSet<>();
        for (VBVModInfo info : this.all) taken.add(info.id());
        for (ModPackage pkg : ModBootstrap.loaded()) {
            String id = pkg.manifest.id;
            if (!taken.add(id)) continue; // never shadow a built-in mod that happens to share the id
            importedIds.add(id);
            this.all.add(new VBVModInfo(id, pkg.manifest.name, pkg.manifest.version, String.join(", ", pkg.manifest.authors),
                pkg.manifest.description, pkg.icon != null ? ModAssets.iconLocation(id) : "minecraft:textures/misc/unknown_pack.png", false));
        }
    }

    private int listBottom() { return height - 36; }
    private int visibleRows() { return Math.max(1, (listBottom() - LIST_TOP - 4) / ROW_HEIGHT); }
    private int maxListScroll() { return Math.max(0, shown.size() - visibleRows()); }
    private boolean listOverflows() { return shown.size() > visibleRows(); }
    private int rowWidth() { return paneWidth - (listOverflows() ? 18 : 12); }
    private int descVisibleLines() { return Math.max(1, (listBottom() - DESC_TOP - 6) / (font.lineHeight + 1)); }

    @Override
    protected void init() {
        super.init();
        // A key that is still held when this screen opens only arms the close on its release, so
        // the browser's key repeats cannot shut the menu again at once. Opening with the mouse
        // leaves the key up, which arms the close straight away.
        closeArmed = !InputConstants.isKeyDown(Minecraft.getInstance().getWindow(),
            VBVKeybinds.code(VBVKeybinds.MODS));
        favorites.clear();
        for (String id : VBVConfigStore.modsFavorites().split(",")) {
            String trimmed = id.trim();
            if (!trimmed.isEmpty()) favorites.add(trimmed);
        }
        rememberedId = VBVConfigStore.modsSelected();
        listScroll = VBVConfigStore.modsScroll();
        paneWidth = width / 2 - 8;
        rightPaneX = width - paneWidth;
        int searchWidth = paneWidth - 32 - 22;
        searchBoxX = paneWidth / 2 - searchWidth / 2 - 11;
        searchBox = new EditBox(font, searchBoxX, 22, searchWidth, 20, Component.literal("Search"));
        searchBox.setValue(searchText);
        searchBox.setResponder(text -> { searchText = text; listScroll = 0; refilter(); });
        addRenderableWidget(searchBox);
        int sortWidth = font.width("Sort: Z-A") + 28;
        int filtersWidth = sortWidth;
        int searchRowWidth = searchBoxX + searchWidth + 22;
        filtersX = searchRowWidth - filtersWidth + 1;
        sortButton = Button.builder(Component.literal(sortLabel()), button -> {
            ascending = !ascending; button.setMessage(Component.literal(sortLabel())); refilter();
        }).bounds(filtersX, 45, sortWidth, 20).build();
        addRenderableWidget(sortButton);
        // The turn-off button and the config button are both small squares, so the knob and the
        // crossed-out icon read as icons rather than as buttons with a hidden label.
        disableButton = Button.builder(Component.empty(), button -> toggleSelectedMod())
            .bounds(width - 50, RIGHT_PANE_Y, 20, 20)
            .tooltip(Tooltip.create(Component.literal("Turn off"))).build();
        addRenderableWidget(disableButton);
        configButton = Button.builder(Component.empty(), button -> {
            if (selected == null || !selectedConfigurable || !configButton.active) return;
            if ("simple-hud-enhanced".equals(selected.id())) VBVNav.open(new VBVSimpleHudConfigScreen(this));
            else if ("ukus-armor-hud".equals(selected.id())) VBVNav.open(new VBVArmorHudConfigScreen(this));
            else if ("punchy".equals(selected.id())) VBVNav.open(new VBVPunchyConfigScreen(this));
            else if ("vbv-optifine".equals(selected.id())) VBVNav.open(new VBVOptifineScreen(this));
            else if ("custom-crosshair".equals(selected.id())) VBVNav.open(new VBVCrosshairScreen(this));
            else if ("vbv-screenshot-manager".equals(selected.id())) VBVNav.open(new VBVScreenshotsScreen(this));
            else if ("vbv-polytone".equals(selected.id())) VBVNav.open(new VBVPolytoneScreen(this));
            else if ("litematica".equals(selected.id())) VBVNav.open(new VBVLitematicaScreen(this));
            else if (java.util.Arrays.asList("gamma-utils", "zoomify", "betterf3", "mouse-tweaks", "jade", "betteradvancements", "enchdesc", "custom-crosshair", "shulkerboxtooltip", "vbv-potion-hud", "vbv-inventory-sorter", "chatheads", "shieldfixes", "shieldstatus", "statuseffecttimer").contains(selected.id()))
                VBVNav.open(new VBVFeatureConfigScreen(this, selected.id(), selected.name()));
        }).bounds(width - 26, RIGHT_PANE_Y, 20, 20)
            .tooltip(Tooltip.create(Component.literal("Config"))).build();
        addRenderableWidget(configButton);
        favoriteButton = Button.builder(Component.literal("*"), button -> toggleFavorite())
            .bounds(width - 82, RIGHT_PANE_Y, 24, 20).build();
        addRenderableWidget(favoriteButton);
        addFooter();
        applyFilterVisibility();
        refilter();
        int selectedIndex = selected == null ? -1 : shown.indexOf(selected);
        if (selectedIndex >= 0) {
            if (selectedIndex < listScroll) listScroll = selectedIndex;
            else if (selectedIndex >= listScroll + visibleRows()) listScroll = selectedIndex - visibleRows() + 1;
            listScroll = Math.max(0, Math.min(listScroll, maxListScroll()));
        }
    }

    /**
     * The bottom row holds the screens reached from the Mods list. The buttons are measured from
     * their labels instead of using fixed offsets, so the row stays centred and the four of them
     * never overlap when the GUI is narrow.
     */
    private void addFooter() {
        String[] labels = {"World Map", "HUD Editor", "Imported Mods...", "Done"};
        int gap = 6;
        int[] widths = new int[labels.length];
        int total = gap * (labels.length - 1);
        for (int i = 0; i < labels.length; i++) {
            widths[i] = font.width(labels[i]) + 20;
            total += widths[i];
        }
        int available = width - 8;
        if (total > available) {
            // Very narrow GUIs: take the excess from every button, down to a readable minimum.
            int trim = (total - available + labels.length - 1) / labels.length;
            total = gap * (labels.length - 1);
            for (int i = 0; i < widths.length; i++) {
                widths[i] = Math.max(40, widths[i] - trim);
                total += widths[i];
            }
        }
        int x = Math.max(4, (width - total) / 2);
        int y = height - 28;
        addRenderableWidget(Button.builder(Component.literal(labels[0]), button -> VBVNav.open(new VBVWorldMapScreen(this)))
            .bounds(x, y, widths[0], 20).build());
        x += widths[0] + gap;
        addRenderableWidget(Button.builder(Component.literal(labels[1]), button -> VBVNav.open(new VBVHudEditorScreen(this)))
            .bounds(x, y, widths[1], 20).build());
        x += widths[1] + gap;
        addRenderableWidget(Button.builder(Component.literal(labels[2]), button -> VBVNav.open(new VBVImportedModsScreen(this)))
            .bounds(x, y, widths[2], 20).build());
        x += widths[2] + gap;
        addRenderableWidget(Button.builder(Component.literal(labels[3]), button -> VBVNav.open(parent))
            .bounds(x, y, widths[3], 20).build());
    }

    private void applyFilterVisibility() { sortButton.visible = filtersShown; }
    private String sortLabel() { return ascending ? "Sort: A-Z" : "Sort: Z-A"; }

    private void refilter() {
        String query = searchText.trim().toLowerCase(Locale.ROOT);
        shown.clear();
        for (VBVModInfo info : all) {
            if (!query.isEmpty() && !matches(info, query)) continue;
            shown.add(info);
        }
        Comparator<VBVModInfo> byName = Comparator.comparing(VBVModInfo::name, String.CASE_INSENSITIVE_ORDER);
        if (!ascending) byName = byName.reversed();
        // Favourites stay pinned above the rest of the list, then the chosen name order applies.
        shown.sort(Comparator.comparing((VBVModInfo info) -> !favorites.contains(info.id())).thenComparing(byName));
        if (selected == null || !shown.contains(selected)) {
            VBVModInfo remembered = null;
            for (VBVModInfo info : shown) {
                if (info.id().equals(rememberedId)) { remembered = info; break; }
            }
            select(remembered != null ? remembered : (shown.isEmpty() ? null : shown.get(0)));
        }
        listScroll = Math.max(0, Math.min(listScroll, maxListScroll()));
    }

    private static boolean matches(VBVModInfo info, String query) {
        return String.valueOf(info.name()).toLowerCase(Locale.ROOT).contains(query)
            || String.valueOf(info.id()).toLowerCase(Locale.ROOT).contains(query)
            || String.valueOf(info.authors()).toLowerCase(Locale.ROOT).contains(query)
            || String.valueOf(info.description()).toLowerCase(Locale.ROOT).contains(query);
    }

    private void select(VBVModInfo info) {
        selected = info; descScroll = 0;
        selectedConfigurable = info != null && hasConfig(info.id());
        if (configButton != null) configButton.visible = selectedConfigurable;
        if (info != null) {
            rememberedId = info.id();
            VBVConfigStore.setModsSelected(info.id());
        }
        updateFavoriteButton();
        updateDisableButton();
        rebuildDescription();
    }

    /** The mods whose own screen is opened by Config; the rest have nothing to configure. */
    private static boolean hasConfig(String id) {
        return "simple-hud-enhanced".equals(id)
            || "ukus-armor-hud".equals(id)
            || "punchy".equals(id)
            || "vbv-optifine".equals(id)
            || "vbv-screenshot-manager".equals(id)
            || "vbv-polytone".equals(id)
            || "litematica".equals(id)
            || "custom-crosshair".equals(id)
            || java.util.Arrays.asList("gamma-utils", "zoomify", "betterf3", "mouse-tweaks", "jade", "betteradvancements", "enchdesc", "vbv-potion-hud", "vbv-inventory-sorter", "chatheads", "shieldfixes", "shieldstatus", "statuseffecttimer").contains(id);
    }

    /**
     * The square button beside Config: it shows the crossed-out icon and switches the selected mod
     * off, or back on. Mods that are always on hide it. Config is only usable while the mod is on,
     * so a turned-off mod cannot open a page whose changes would not be applied.
     */
    private void updateDisableButton() {
        boolean canToggle = selected != null && VBVModToggles.canToggle(selected.id());
        if (disableButton != null) {
            disableButton.visible = canToggle;
            if (canToggle) {
                boolean on = VBVModToggles.isEnabled(selected.id());
                disableButton.setTooltip(Tooltip.create(Component.literal(on
                    ? "Turn " + selected.name() + " off" : "Turn " + selected.name() + " on")));
            }
        }
        if (configButton != null && configButton.visible) {
            configButton.active = selected != null && VBVModToggles.isEnabled(selected.id());
        }
    }

    private void toggleSelectedMod() {
        if (selected == null || !VBVModToggles.canToggle(selected.id())) return;
        boolean bundledPack = VBVEmbeddedPacks.isPackId(selected.id());
        boolean optifine = "vbv-optifine".equals(selected.id());
        VBVModToggles.setEnabled(selected.id(), !VBVModToggles.isEnabled(selected.id()));
        updateDisableButton();
        rebuildDescription();
        if (bundledPack || optifine) {
            try {
                Minecraft minecraft = Minecraft.getInstance();
                if (minecraft != null) minecraft.reloadResourcePacks();
            } catch (RuntimeException ignored) {
                // The next resource reload still picks up the saved switch.
            }
        }
    }

    private void toggleFavorite() {
        if (selected == null) return;
        if (!favorites.remove(selected.id())) favorites.add(selected.id());
        StringBuilder ids = new StringBuilder();
        for (String id : favorites) {
            if (ids.length() > 0) ids.append(',');
            ids.append(id);
        }
        VBVConfigStore.setModsFavorites(ids.toString());
        refilter();
        updateFavoriteButton();
    }

    private void updateFavoriteButton() {
        if (favoriteButton == null) return;
        boolean visible = selected != null;
        favoriteButton.visible = visible;
        if (!visible) return;
        boolean favorite = favorites.contains(selected.id());
        favoriteButton.setMessage(Component.literal(favorite ? "*" : "+"));
        favoriteButton.setTooltip(Tooltip.create(Component.literal(
            favorite ? "Remove from favourites" : "Add to favourites")));
    }

    private void rebuildDescription() {
        descLines.clear(); descColors.clear();
        if (selected == null || font == null) return;
        int wrapWidth = paneWidth - 6 - 18;
        addWrapped(String.valueOf(selected.description()), wrapWidth, 0xFFAAAAAA);
        if (favorites.contains(selected.id())) {
            addLine("", 0xFFAAAAAA);
            addLine("Favourite", VBVTheme.accent());
        }
        if (VBVModToggles.canToggle(selected.id())) {
            addLine("", 0xFFAAAAAA); addLine("State", 0xFFFFFFFF);
            addWrapped(VBVModToggles.isEnabled(selected.id())
                ? "On. Turn it off with the button beside Config; its Config page closes while it is off."
                : "Off. Its feature is not running; press the same button again to bring it back. Config stays closed while it is off.",
                wrapWidth, VBVModToggles.isEnabled(selected.id()) ? 0xFFAAAAAA : 0xFFFFB070);
        }
        addLine("", 0xFFAAAAAA); addLine("Type", 0xFFFFFFFF);
        addWrapped(importedIds.contains(selected.id()) ? "Imported mod (managed under Imported Mods...)"
            : selected.resourcePackMod() ? "Resource-pack client mod" : "Native client mod", wrapWidth, 0xFFAAAAAA);
        addLine("", 0xFFAAAAAA); addLine("Mod ID", 0xFFFFFFFF);
        addWrapped(String.valueOf(selected.id()), wrapWidth, 0xFFAAAAAA);
    }
    private void addLine(String text, int color) { descLines.add(text); descColors.add(color); }
    private void addWrapped(String text, int width, int color) { for (String line : wrap(text, width, Integer.MAX_VALUE)) addLine(line, color); }

    private List<String> wrap(String text, int maxWidth, int maxLines) {
        List<String> lines = new ArrayList<>(); if (text == null) return lines;
        StringBuilder current = new StringBuilder();
        for (String word : text.replace("\n", " ").split(" ")) {
            if (word.isEmpty()) continue;
            String candidate = current.length() == 0 ? word : current + " " + word;
            if (font.width(candidate) <= maxWidth) { current.setLength(0); current.append(candidate); continue; }
            if (current.length() > 0) { lines.add(current.toString()); current.setLength(0); }
            String rest = word;
            while (font.width(rest) > maxWidth && rest.length() > 1) {
                int cut = rest.length() - 1;
                while (cut > 1 && font.width(rest.substring(0, cut)) > maxWidth) cut--;
                lines.add(rest.substring(0, cut)); rest = rest.substring(cut);
            }
            current.append(rest);
        }
        if (current.length() > 0) lines.add(current.toString());
        if (lines.size() > maxLines) { List<String> trimmed = new ArrayList<>(lines.subList(0, maxLines)); trimmed.set(maxLines - 1, ellipsize(trimmed.get(maxLines - 1) + "...", maxWidth)); return trimmed; }
        return lines;
    }
    private String ellipsize(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String body = text.endsWith("...") ? text.substring(0, text.length() - 3) : text;
        while (!body.isEmpty() && font.width(body + "...") > maxWidth) body = body.substring(0, body.length() - 1);
        return body + "...";
    }

    private void moveSelection(int delta) {
        if (shown.isEmpty()) return;
        int index = selected == null ? 0 : Math.max(0, shown.indexOf(selected));
        index = Math.max(0, Math.min(shown.size() - 1, index + delta)); select(shown.get(index));
        if (index < listScroll) listScroll = index;
        if (index >= listScroll + visibleRows()) listScroll = index - visibleRows() + 1;
        listScroll = Math.max(0, Math.min(listScroll, maxListScroll()));
    }
    @Override public boolean keyReleased(KeyEvent input) {
        if (VBVKeybinds.mods(input)) closeArmed = true;
        return super.keyReleased(input);
    }
    @Override public boolean keyPressed(KeyEvent input) {
        // The key that opens this menu closes it again, so one hotkey works both ways. The close
        // only fires after the opening press was released, and a focused search box keeps its
        // letters instead of closing the screen.
        if (closeArmed && getFocused() != searchBox && VBVKeybinds.mods(input)) {
            onClose();
            return true;
        }
        if (input.isUp()) { moveSelection(-1); return true; }
        if (input.isDown()) { moveSelection(1); return true; }
        return super.keyPressed(input);
    }
    @Override public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
        if (super.mouseClicked(click, doubleClick)) return true;
        double mx = click.x(), my = click.y(); int rowLeft = 6;
        if (mx >= rowLeft && mx <= rowLeft + rowWidth() && my >= LIST_TOP && my < listBottom()) {
            for (int k = 0; k < visibleRows(); k++) {
                int index = listScroll + k; if (index >= shown.size()) break;
                int top = LIST_TOP + 4 + k * ROW_HEIGHT - 2;
                if (my >= top && my < top + ROW_HEIGHT) {
                    VBVModInfo info = shown.get(index);
                    // A row is drawn, not a widget, so the search box would keep the keyboard
                    // focus (and eat the Mods key) until another widget was clicked.
                    setFocused(null);
                    if (doubleClick) VBVNav.open(new VBVModDetailsScreen(this, info));
                    else select(info);
                    return true;
                }
            }
        }
        return false;
    }
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int step = scrollY > 0 ? -1 : scrollY < 0 ? 1 : 0; if (step == 0) return false;
        if (mouseX < paneWidth) {
            listScroll = Math.max(0, Math.min(maxListScroll(), listScroll + step));
            VBVConfigStore.setModsScroll(listScroll);
        }
        else { int max = Math.max(0, descLines.size() - descVisibleLines()); descScroll = Math.max(0, Math.min(max, descScroll + step)); }
        return true;
    }
    @Override public void onClose() {
        VBVConfigStore.setModsScroll(listScroll);
        if (selected != null) VBVConfigStore.setModsSelected(selected.id());
        // Flush every pending mod switch here as well as on the switch itself. Saving the whole
        // store on close makes a toggle durable before the player walks away from this screen.
        VBVConfigStore.saveAll();
        VBVNav.open(parent);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        // Draw the icon on top of the button's own background; the label is empty so only the knob shows.
        // The uploaded pixel art is sampled whole at its own size, and the brightened knob shows on hover.
        if (configButton != null && configButton.visible) {
            Identifier icon = configButton.active && configButton.isMouseOver(mouseX, mouseY) ? CONFIG_ICON_HOVER : CONFIG_ICON;
            int[] size = iconTextureSize(icon);
            int cx = configButton.getX() + 2;
            int cy = configButton.getY() + 2;
            graphics.blit(RenderPipelines.GUI_TEXTURED, icon, cx, cy, 0, 0, 16, 16, size[0], size[1], size[0], size[1]);
            // A turned-off mod keeps its square Config button visible but dimmed, so it is clear
            // the page is there and simply cannot be opened until the mod is back on.
            if (!configButton.active) graphics.fill(cx, cy, cx + 16, cy + 16, 0xA0000000);
        }
        if (disableButton != null && disableButton.visible) {
            int[] size = iconTextureSize(DISABLE_ICON);
            int dx = disableButton.getX() + 2;
            int dy = disableButton.getY() + 2;
            graphics.blit(RenderPipelines.GUI_TEXTURED, DISABLE_ICON, dx, dy, 0, 0, 16, 16, size[0], size[1], size[0], size[1]);
            // The icon is the same in both states; the dimming (and its tooltip) says the mod is off.
            if (selected != null && !VBVModToggles.isEnabled(selected.id())) graphics.fill(dx, dy, dx + 16, dy + 16, 0xA0000000);
        }
        String title = "Mods"; graphics.text(font, title, paneWidth / 2 - font.width(title) / 2, 8, 0xFFFFFFFF, true);
        drawCount(graphics); drawPanel(graphics, 0, paneWidth, LIST_TOP, listBottom()); drawList(graphics);
        drawPanel(graphics, rightPaneX, width, DESC_TOP, listBottom()); drawDetails(graphics); drawDescription(graphics);
    }
    private void drawCount(GuiGraphicsExtractor graphics) {
        // Resource packs are installed and active but are not listed here, so do not count them in "Showing x/y".
        int total = 0;
        for (VBVModInfo info : all) total++;
        String full = shown.size() == total ? "Showing " + total + " mods" : "Showing " + shown.size() + "/" + total + " mods";
        String text = full; if (filtersShown && searchBoxX + font.width(full) > filtersX - 5) text = shown.size() + " mods";
        graphics.text(font, text, searchBoxX, 52, 0xFFFFFFFF, true);
    }
    private void drawPanel(GuiGraphicsExtractor graphics, int x1, int x2, int top, int bottom) {
        VBVUi.panel(graphics, x1, top, x2 - x1, bottom - top);
    }
    private void drawList(GuiGraphicsExtractor graphics) {
        int rowLeft = 6, rowWidth = rowWidth();
        for (int k = 0; k < visibleRows(); k++) {
            int index = listScroll + k; if (index >= shown.size()) break; VBVModInfo info = shown.get(index); int y = LIST_TOP + 4 + k * ROW_HEIGHT;
            if (info == selected) { graphics.fill(rowLeft - 2, y - 2, rowLeft + rowWidth + 2, y + ICON + 2, 0xFFFFFFFF); graphics.fill(rowLeft - 1, y - 1, rowLeft + rowWidth + 1, y + ICON + 1, 0xFF000000); }
            if (favorites.contains(info.id())) graphics.fill(rowLeft - 4, y, rowLeft - 2, y + ICON, VBVTheme.accent());
            drawIcon(graphics, info, rowLeft, y, ICON);
            int textX = rowLeft + ICON + 3, maxNameWidth = rowWidth - ICON - 3;
            String name = ellipsize(String.valueOf(info.name()), maxNameWidth); graphics.text(font, name, textX, y + 4, 0xFFFFFFFF, true);
            drawBadges(graphics, info, textX + font.width(name) + 2, y + 4, rowLeft + rowWidth);
            List<String> summary = wrap(String.valueOf(info.description()), rowWidth - ICON - 7, 1);
            for (int i = 0; i < summary.size(); i++) graphics.text(font, summary.get(i), textX + 4, y + font.lineHeight + 5 + i * font.lineHeight, 0xFF808080, false);
        }
        drawScrollbar(graphics, paneWidth - 6, LIST_TOP, listBottom(), shown.size(), visibleRows(), listScroll);
    }
    private void drawDetails(GuiGraphicsExtractor graphics) {
        if (selected == null) return; int x = rightPaneX;
        drawIcon(graphics, selected, x + 2, RIGHT_PANE_Y, ICON);
        int imageOffset = ICON + 8;
        // Badges stop before the leftmost corner button that is actually drawn (favourite, then turn-off,
        // then Config), so a long name or the badges never run under one of them.
        int badgeMaxX = width - 4;
        if (favoriteButton != null && favoriteButton.visible) badgeMaxX = Math.min(badgeMaxX, favoriteButton.getX() - 4);
        if (disableButton != null && disableButton.visible) badgeMaxX = Math.min(badgeMaxX, disableButton.getX() - 4);
        if (configButton != null && configButton.visible) badgeMaxX = Math.min(badgeMaxX, configButton.getX() - 4);
        int maxNameWidth = badgeMaxX - (x + imageOffset);
        String name = ellipsize(String.valueOf(selected.name()), maxNameWidth); graphics.text(font, name, x + imageOffset, RIGHT_PANE_Y + 4, 0xFFFFFFFF, true);
        drawBadges(graphics, selected, x + imageOffset + font.width(name) + 2, RIGHT_PANE_Y + 8, badgeMaxX);
        int lineSpacing = font.lineHeight + 1;
        graphics.text(font, String.valueOf(selected.version()), x + imageOffset, RIGHT_PANE_Y + 8 + lineSpacing, 0xFFAAAAAA, true);
        List<String> authors = wrap("By " + selected.authors(), paneWidth - imageOffset - 4, 1);
        if (!authors.isEmpty()) graphics.text(font, authors.get(0), x + imageOffset, RIGHT_PANE_Y + 8 + lineSpacing * 2, 0xFFAAAAAA, true);
    }
    private void drawDescription(GuiGraphicsExtractor graphics) {
        int lineHeight = font.lineHeight + 1, visible = descVisibleLines();
        for (int k = 0; k < visible; k++) { int index = descScroll + k; if (index >= descLines.size()) break; graphics.text(font, descLines.get(index), rightPaneX + 6, DESC_TOP + 4 + k * lineHeight, descColors.get(index), false); }
        drawScrollbar(graphics, width - 6, DESC_TOP, listBottom(), descLines.size(), visible, descScroll);
    }
    private void drawScrollbar(GuiGraphicsExtractor graphics, int x, int top, int bottom, int total, int visible, int scroll) {
        if (total <= visible) return; int track = bottom - top, thumb = Math.max(32, track * visible / total), range = total - visible, thumbY = top + (track - thumb) * scroll / range;
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SCROLLER_BACKGROUND, x, top, 6, track);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, SCROLLER, x, thumbY, 6, thumb);
    }

    /**
     * Draw the real mod icon when the resource exists. A missing or unreadable icon falls back to
     * a deterministic letter badge, but nothing is painted underneath a valid icon: transparent
     * art (AppleSkin, Uku's Armor HUD, ...) must show through instead of a coloured square.
     */
    private void drawIcon(GuiGraphicsExtractor graphics, VBVModInfo info, int x, int y, int size) {
        try {
            String path = String.valueOf(info.iconPath());
            Identifier icon = path.contains(":") ? Identifier.parse(path) : Identifier.withDefaultNamespace(path);
            int[] dims = importedIds.contains(info.id()) ? ModBootstrap.iconSize(info.id()) : null;
            int tw = dims != null ? dims[0] : 64;
            int th = dims != null ? dims[1] : 64;
            // Draw only the icon itself. The old letter badge was painted underneath every icon,
            // so transparent art (AppleSkin, Uku's Armor HUD, ...) showed a coloured square.
            if (iconExists(icon)) {
                graphics.blit(RenderPipelines.GUI_TEXTURED, icon, x, y, 0, 0, size, size, tw, th, tw, th);
                return;
            }
        } catch (RuntimeException ignored) {
            // Fall through to the readable letter badge.
        }
        int h = String.valueOf(info.id()).hashCode();
        int r = 60 + (h & 0x9F), g = 60 + ((h >> 8) & 0x9F), b = 60 + ((h >> 16) & 0x9F);
        graphics.fill(x, y, x + size, y + size, 0xFF000000 | (r << 16) | (g << 8) | b);
        String name = String.valueOf(info.name());
        String letter = name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(Locale.ROOT);
        graphics.text(font, letter, x + (size - font.width(letter)) / 2, y + (size - font.lineHeight) / 2 + 1, 0xFFFFFFFF, true);
    }

    /** True when the icon is a real resource; missing icons still need the letter fallback. */
    private static boolean iconExists(Identifier icon) {
        try {
            return Minecraft.getInstance().getResourceManager().getResource(icon).isPresent();
        } catch (RuntimeException ignored) {
            return false;
        }
    }
    /** The texture's own pixel size, so the Config knob art is drawn as uploaded instead of being rescaled to 64x64. */
    private static int[] iconTextureSize(Identifier icon) {
        try {
            GpuTexture texture = Minecraft.getInstance().getTextureManager().getTexture(icon).getTexture();
            return new int[] {Math.max(1, texture.getWidth(0)), Math.max(1, texture.getHeight(0))};
        } catch (RuntimeException ignored) {
            return new int[] {64, 64};
        }
    }
    private void drawBadges(GuiGraphicsExtractor graphics, VBVModInfo info, int startX, int y, int maxX) {
        // Imported mods are not built into the client, so the badge must not call them a Client mod.
        int x = importedIds.contains(info.id())
            ? drawBadge(graphics, startX, y, maxX, "Imported", 0xFF2B7C4B, 0xFF0E5530)
            : drawBadge(graphics, startX, y, maxX, "Client", 0xFF2B4B7C, 0xFF0E2A55);
        if (info.resourcePackMod()) drawBadge(graphics, x, y, maxX, "Pack", 0xFF7A2B7C, 0xFF510D54);
    }
    private int drawBadge(GuiGraphicsExtractor graphics, int x, int y, int maxX, String label, int outline, int fill) {
        int tagWidth = font.width(label) + 6; if (x + tagWidth >= maxX) return x; int lh = font.lineHeight;
        graphics.fill(x + 1, y - 1, x + tagWidth, y, outline); graphics.fill(x, y, x + 1, y + lh, outline); graphics.fill(x + 1, y + lh, x + tagWidth, y + lh + 1, outline); graphics.fill(x + tagWidth, y, x + tagWidth + 1, y + lh, outline); graphics.fill(x + 1, y, x + tagWidth, y + lh, fill);
        graphics.text(font, label, (int)(x + 1 + (tagWidth - font.width(label)) / 2.0F), y + 1, 0xFFCACACA, false); return x + tagWidth + 3;
    }
}
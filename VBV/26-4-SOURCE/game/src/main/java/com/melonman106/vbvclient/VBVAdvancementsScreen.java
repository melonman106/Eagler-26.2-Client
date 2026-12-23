package com.melonman106.vbvclient;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import net.minecraft.ChatFormatting;
import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.advancements.AdvancementProgress;
import net.minecraft.advancements.AdvancementRequirements;
import net.minecraft.advancements.AdvancementTree;
import net.minecraft.advancements.CriterionProgress;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.advancements.AdvancementTab;
import net.minecraft.client.gui.screens.advancements.AdvancementTabType;
import net.minecraft.client.gui.screens.advancements.AdvancementWidget;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientAdvancements;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.protocol.game.ServerboundSeenAdvancementsPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.item.ItemStack;

/**
 * Better Advancements, rebuilt natively on the game's own advancement tree.
 *
 * <p>The screen draws the vanilla 252x140 advancement window with vanilla tab sprites on each side
 * and the vanilla Done button; the tree can be dragged, scrolled and zoomed (Ctrl + wheel). An advancement tooltip lists its requirements,
 * with a green tick for each obtained criterion, when it has more than one requirement. Tabs
 * keep their own scroll position, can be sorted by name, and a mouse wheel moves through long
 * tab rows on small screens. The tree widgets, their layout, connector lines and progress
 * frames come from the game's own {@code AdvancementTab} and {@code AdvancementWidget}, so a
 * resource pack and the server's advancement data are drawn exactly as vanilla would.</p>
 *
 * <p>The Mods page switch opens the vanilla screen instead when this port is turned off.</p>
 */
public final class VBVAdvancementsScreen extends Screen implements ClientAdvancements.Listener {
    private static final Identifier WINDOW_LOCATION = Identifier.withDefaultNamespace("textures/gui/advancements/window.png");
    private static final int WINDOW_WIDTH = 252;
    private static final int WINDOW_HEIGHT = 140;
    private static final int INSIDE_X = 9;
    private static final int INSIDE_Y = 18;
    private static final int INSIDE_WIDTH = 234;
    private static final int INSIDE_HEIGHT = 113;
    private static final int TITLE_COLOR = 0xFF404040;
    private static final Identifier DEFAULT_BACKGROUND =
        Identifier.withDefaultNamespace("textures/gui/advancements/backgrounds/stone.png");

    private final ClientAdvancements advancements;
    private final Screen lastScreen;
    /** Only used as the screen argument the game's own tab objects ask for; never displayed. */
    private final AdvancementsScreen owner;
    private final List<TabEntry> tabs = new ArrayList<>();
    private final Map<AdvancementHolder, TabEntry> tabsByRoot = new LinkedHashMap<>();
    private final Map<AdvancementHolder, AdvancementProgress> progress = new LinkedHashMap<>();
    private final Map<AdvancementHolder, float[]> savedScroll = new LinkedHashMap<>();

    private TabEntry selected;
    private TabEntry hoveredTab;
    private AdvancementNode hoveredNode;
    private int page;
    private float zoom = 1.0F;
    private float scrollX;
    private float scrollY;
    private boolean centerPending = true;
    private boolean dragging;
    /** False during init, while the client's saved tab is being restored. */
    private boolean opened;

    private int windowLeft;
    private int windowTop;
    private int contentLeft;
    private int contentTop;
    private int contentRight;
    private int contentBottom;
    private int tabRows = 5;
    private int pageSize = 10;

    public VBVAdvancementsScreen(ClientAdvancements advancements, Screen lastScreen) {
        super(Component.translatable("gui.advancements"));
        this.advancements = advancements;
        this.lastScreen = lastScreen;
        this.owner = new AdvancementsScreen(advancements);
    }

    @Override
    protected void init() {
        super.init();
        this.owner.width = this.width;
        this.owner.height = this.height;
        if (this.selected != null) {
            this.savedScroll.put(this.selected.root.holder(),
                new float[] {this.scrollX, this.scrollY});
        }
        // Rebuild from the client tree, as the vanilla screen does. This also drops tabs whose
        // root left while the screen was closed and keeps a resize from using stale widgets.
        this.tabs.clear();
        this.tabsByRoot.clear();
        this.progress.clear();
        this.selected = null;
        this.hoveredTab = null;
        this.hoveredNode = null;
        this.opened = false;
        this.advancements.setListener(this);
        if (this.selected == null && !this.tabs.isEmpty()) {
            select(this.tabs.get(0), true);
        }
        // A resize or reopen keeps the restored tab, but the server still needs the openedTab
        // packet so its display and criteria state match the tree on screen.
        if (this.selected != null) {
            this.advancements.setSelectedTab(this.selected.root.holder(), true);
        }
        layout();
        addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, button -> onClose())
            .bounds((this.width - 200) / 2, doneY(), 200, 20).build());
        this.opened = true;
    }

    // ------------------------------------------------------------- advancement events

    @Override
    public void onAdvancementsUpdated() {
        AdvancementHolder previousSelected = this.selected != null ? this.selected.root.holder() : null;
        Map<AdvancementHolder, TabEntry> oldByRoot = new LinkedHashMap<>(this.tabsByRoot);
        this.tabs.clear();
        this.tabsByRoot.clear();
        AdvancementTree tree = this.advancements.tree();
        for (AdvancementNode root : tree.roots()) {
            Optional<DisplayInfo> display = root.advancement().display();
            if (display.isEmpty()) {
                continue;
            }
            TabEntry known = oldByRoot.remove(root.holder());
            AdvancementTab tab = known != null ? known.tab : createTab(root, display.get());
            if (tab == null) {
                continue;
            }
            TabEntry entry = new TabEntry(root, display.get(), tab);
            this.tabs.add(entry);
            this.tabsByRoot.put(root.holder(), entry);
        }
        for (AdvancementNode task : tree.tasks()) {
            TabEntry entry = this.tabsByRoot.get(task.root().holder());
            if (entry == null || entry.nodes.contains(task)) {
                continue;
            }
            try {
                entry.tab.addAdvancement(task);
            } catch (RuntimeException ignored) {
                // A broken advancement must not stop the rest of the tree from opening.
                continue;
            }
            entry.nodes.add(task);
        }
        this.progress.clear();
        this.progress.putAll(this.advancements.progress());
        for (Map.Entry<AdvancementHolder, AdvancementProgress> known : this.progress.entrySet()) {
            AdvancementNode node = tree.get(known.getKey());
            TabEntry entry = node == null ? null : this.tabsByRoot.get(node.root().holder());
            AdvancementWidget widget = entry == null ? null : entry.tab.getWidget(known.getKey());
            if (widget != null) {
                widget.setProgress(known.getValue());
            }
        }
        sortTabs();
        if (previousSelected != null) {
            TabEntry kept = this.tabsByRoot.get(previousSelected);
            this.selected = kept;
            if (kept == null) {
                this.centerPending = true;
            }
        }
        if (this.selected == null && this.opened && !this.tabs.isEmpty()) {
            select(this.tabs.get(0), true);
        }
    }

    /** Builds a tab for one root with the game's own tree widgets (like vanilla AdvancementTab.create). */
    private AdvancementTab createTab(AdvancementNode root, DisplayInfo display) {
        try {
            AdvancementWidget rootWidget = AdvancementWidget.createWidget(this.minecraft, root);
            if (rootWidget == null) {
                return null;
            }
            Identifier background = display.background()
                .map(net.minecraft.core.ClientAsset.ResourceTexture::texturePath)
                .orElse(DEFAULT_BACKGROUND);
            return new AdvancementTab(this.minecraft, this.owner, AdvancementTabType.LEFT, 0,
                rootWidget, display.icon(), display.title(), background);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @Override
    public void onSelectedTabChanged(AdvancementHolder holder) {
        if (holder == null) {
            return;
        }
        TabEntry entry = this.tabsByRoot.get(holder);
        if (entry != null && entry != this.selected) {
            applySelection(entry);
        }
    }

    @Override
    public void onAdvancementsCleared() {
        this.tabs.clear();
        this.tabsByRoot.clear();
        this.progress.clear();
        this.savedScroll.clear();
        this.selected = null;
        this.hoveredNode = null;
        this.centerPending = true;
        this.page = 0;
    }

    // ------------------------------------------------------------- selection and sorting

    private void select(TabEntry entry, boolean tellServer) {
        if (entry == null) {
            return;
        }
        if (entry == this.selected) {
            // Clicking the active tab only refreshes the server state; it must not recenter.
            if (tellServer) {
                this.advancements.setSelectedTab(entry.root.holder(), true);
            }
            return;
        }
        applySelection(entry);
        if (tellServer) {
            this.advancements.setSelectedTab(entry.root.holder(), true);
        }
    }

    private void applySelection(TabEntry entry) {
        if (this.selected != null && this.selected != entry) {
            this.savedScroll.put(this.selected.root.holder(),
                new float[] {this.scrollX, this.scrollY});
        }
        this.selected = entry;
        float[] saved = this.savedScroll.get(entry.root.holder());
        if (saved != null) {
            this.scrollX = saved[0];
            this.scrollY = saved[1];
            this.centerPending = false;
        } else {
            this.scrollX = 0.0F;
            this.scrollY = 0.0F;
            this.centerPending = true;
        }
        int index = this.tabs.indexOf(entry);
        if (index >= 0 && this.pageSize > 0) {
            int start = this.page * this.pageSize;
            if (index < start || index >= start + this.pageSize) {
                this.page = index / this.pageSize;
            }
        }
    }

    private void sortTabs() {
        if (!VBVAdvancements.alphabetical) {
            return;
        }
        this.tabs.sort((a, b) -> a.display.title().getString()
            .compareToIgnoreCase(b.display.title().getString()));
    }

    // ------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
        if (click.button() == 0) {
            layout();
            int pageCount = pageCount();
            if (pageCount > 1) {
                if (inside(click.x(), click.y(), pageLeft(), pagerY(), 14, 14)) {
                    this.page = Math.max(0, this.page - 1);
                    return true;
                }
                if (inside(click.x(), click.y(), pageRight(), pagerY(), 14, 14)) {
                    this.page = Math.min(pageCount - 1, this.page + 1);
                    return true;
                }
            }
            TabEntry tab = tabAt(click.x(), click.y());
            if (tab != null) {
                select(tab, true);
                return true;
            }
            if (insideContent(click.x(), click.y())) {
                if (doubleClick) {
                    this.zoom = 1.0F;
                    this.centerPending = true;
                } else {
                    this.dragging = true;
                }
                return true;
            }
        }
        return super.mouseClicked(click, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (this.dragging) {
            this.scrollX += (float) (dx / this.zoom);
            this.scrollY += (float) (dy / this.zoom);
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        this.dragging = false;
        return super.mouseReleased(event);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        layout();
        if (!insideContent(mouseX, mouseY)) {
            return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
        }
        if (this.minecraft.hasControlDown()) {
            if (scrollY == 0.0) {
                return true;
            }
            float old = this.zoom;
            float next = Math.max(0.4F, Math.min(1.6F,
                old + (scrollY > 0.0 ? 0.1F : -0.1F)));
            if (next != old) {
                float treeX = (float) ((mouseX - this.contentLeft) / old) - this.scrollX;
                float treeY = (float) ((mouseY - this.contentTop) / old) - this.scrollY;
                this.zoom = next;
                this.scrollX = (float) ((mouseX - this.contentLeft) / next) - treeX;
                this.scrollY = (float) ((mouseY - this.contentTop) / next) - treeY;
            }
        } else {
            this.scrollX -= (float) (scrollX * 24.0 / this.zoom);
            this.scrollY -= (float) (scrollY * 24.0 / this.zoom);
        }
        return true;
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (this.minecraft.options.keyAdvancements.matches(event)) {
            onClose();
            return true;
        }
        if (event.key() == VBVKeybinds.sdlScancode(82)) { // R: put the tree back in the middle at normal size.
            this.zoom = 1.0F;
            this.centerPending = true;
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        this.minecraft.gui.setScreen(this.lastScreen);
    }

    @Override
    public void removed() {
        if (this.selected != null) {
            this.savedScroll.put(this.selected.root.holder(),
                new float[] {this.scrollX, this.scrollY});
        }
        this.advancements.setListener(null);
        ClientPacketListener connection = this.minecraft.getConnection();
        if (connection != null) {
            connection.send(ServerboundSeenAdvancementsPacket.closedScreen());
        }
    }

    // ------------------------------------------------------------- drawing

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        layout();
        this.hoveredTab = tabAt(mouseX, mouseY);
        this.hoveredNode = null;

        if (this.selected == null) {
            drawEmpty(graphics);
        } else {
            drawTree(graphics, mouseX, mouseY);
        }
        drawWindow(graphics);
        drawTabs(graphics);
        drawHeader(graphics);
        if (pageCount() > 1) {
            drawPager(graphics);
        }

        if (this.hoveredTab != null && this.tabs.size() > 1) {
            graphics.setTooltipForNextFrame(this.font, this.hoveredTab.display.title(),
                mouseX, mouseY);
        } else if (this.hoveredNode != null && !this.dragging) {
            graphics.setTooltipForNextFrame(tooltipLines(this.hoveredNode), mouseX, mouseY);
        }
    }

    private void layout() {
        this.windowLeft = Math.max(2, (this.width - WINDOW_WIDTH) / 2);
        this.windowTop = Math.max(2, (this.height - WINDOW_HEIGHT) / 2);
        this.contentLeft = this.windowLeft + INSIDE_X;
        this.contentTop = this.windowTop + INSIDE_Y;
        this.contentRight = this.contentLeft + INSIDE_WIDTH;
        this.contentBottom = this.contentTop + INSIDE_HEIGHT;
        this.tabRows = 5;
        this.pageSize = this.tabRows * 2;
        int pages = pageCount();
        if (this.page >= pages) {
            this.page = pages - 1;
        }
        if (this.page < 0) {
            this.page = 0;
        }
        if (this.selected != null) {
            int index = this.tabs.indexOf(this.selected);
            int start = this.page * this.pageSize;
            if (index >= 0 && (index < start || index >= start + this.pageSize)) {
                this.page = index / this.pageSize;
            }
        }
    }

    private int pageCount() {
        if (this.pageSize <= 0 || this.tabs.isEmpty()) {
            return 1;
        }
        return Math.max(1, (this.tabs.size() + this.pageSize - 1) / this.pageSize);
    }

    private int pagerY() {
        return this.windowTop + WINDOW_HEIGHT + 2;
    }

    private int doneY() {
        int y = this.height - 27;
        int belowWindow = this.windowTop + WINDOW_HEIGHT + 4;
        if (y < belowWindow) y = belowWindow;
        return Math.min(y, Math.max(0, this.height - 20));
    }

    private int pageLeft() {
        return this.width / 2 - 48;
    }

    private int pageRight() {
        return this.width / 2 + 36;
    }

    private boolean insideContent(double x, double y) {
        return x >= this.contentLeft && x < this.contentRight
            && y >= this.contentTop && y < this.contentBottom;
    }

    private static boolean inside(double x, double y, int left, int top, int width, int height) {
        return x >= left && x < left + width && y >= top && y < top + height;
    }

    private TabEntry tabAt(double mouseX, double mouseY) {
        if (this.tabs.size() <= 1) {
            return null;
        }
        int start = this.page * this.pageSize;
        int end = Math.min(this.tabs.size(), start + this.pageSize);
        for (int slot = 0; slot < end - start; slot++) {
            int[] box = tabBounds(slot);
            if (inside(mouseX, mouseY, box[0], box[1], box[2], box[3])) {
                return this.tabs.get(start + slot);
            }
        }
        return null;
    }

    /** Screen bounds of one visible tab slot: x, y, width, height. */
    private int[] tabBounds(int slot) {
        boolean rightColumn = slot >= this.tabRows;
        int row = rightColumn ? slot - this.tabRows : slot;
        AdvancementTabType type = rightColumn ? AdvancementTabType.RIGHT : AdvancementTabType.LEFT;
        return new int[] {this.windowLeft + type.getX(0), this.windowTop + type.getY(row),
            type.getWidth(), type.getHeight()};
    }

    private void drawWindow(GuiGraphicsExtractor graphics) {
        graphics.blit(GuiPipeline.TEXTURED, WINDOW_LOCATION, this.windowLeft, this.windowTop,
            0.0F, 0.0F, WINDOW_WIDTH, WINDOW_HEIGHT, 256, 256);
    }

    private void drawHeader(GuiGraphicsExtractor graphics) {
        String name = this.selected == null ? Component.translatable("gui.advancements").getString()
            : this.selected.display.title().getString();
        int done = 0;
        int total = 0;
        if (this.selected != null) {
            for (AdvancementNode node : this.selected.nodes) {
                if (node.advancement().display().isEmpty()) continue;
                total++;
                AdvancementProgress value = this.progress.get(node.holder());
                if (value != null && value.isDone()) done++;
            }
        }
        int textX = this.windowLeft + 8;
        int maxX = this.windowLeft + WINDOW_WIDTH - 8;
        String count = total > 0 ? done + "/" + total : "";
        int countX = maxX - (count.isEmpty() ? 0 : this.font.width(count));
        String title = VBVUi.fit(this.font, name, Math.max(20, countX - textX - (count.isEmpty() ? 0 : 6)));
        graphics.text(this.font, title, textX, this.windowTop + 6, TITLE_COLOR, false);
        if (!count.isEmpty()) {
            graphics.text(this.font, count, countX, this.windowTop + 6, 0xFF606060, false);
        }
    }

    private void drawPager(GuiGraphicsExtractor graphics) {
        if (pageCount() <= 1) {
            return;
        }
        int y = pagerY();
        String pageText = (this.page + 1) + "/" + pageCount();
        boolean canPrev = this.page > 0;
        boolean canNext = this.page < pageCount() - 1;
        graphics.text(this.font, "<", pageLeft() + 2, y, canPrev ? 0xFFFFFFFF : 0xFF777777, false);
        graphics.text(this.font, ">", pageRight() + 2, y, canNext ? 0xFFFFFFFF : 0xFF777777, false);
        graphics.text(this.font, pageText, this.width / 2 - this.font.width(pageText) / 2, y,
            0xFFFFFFFF, false);
        if (this.zoom != 1.0F) {
            String zoomText = (int) (this.zoom * 100) + "%";
            graphics.text(this.font, zoomText, this.width - 8 - this.font.width(zoomText), y,
                0xFFAAAAAA, false);
        }
    }

    private void drawTabs(GuiGraphicsExtractor graphics) {
        if (this.tabs.size() <= 1) {
            return;
        }
        int start = this.page * this.pageSize;
        int end = Math.min(this.tabs.size(), start + this.pageSize);
        int visible = end - start;
        int leftCount = Math.min(visible, this.tabRows);
        int rightCount = Math.max(0, visible - this.tabRows);
        for (int slot = 0; slot < visible; slot++) {
            TabEntry entry = this.tabs.get(start + slot);
            boolean rightColumn = slot >= this.tabRows;
            int row = rightColumn ? slot - this.tabRows : slot;
            int columnCount = rightColumn ? rightCount : leftCount;
            AdvancementTabType type = rightColumn ? AdvancementTabType.RIGHT : AdvancementTabType.LEFT;
            int tabX = this.windowLeft + type.getX(0);
            int tabY = this.windowTop + type.getY(row);
            // The vanilla tab sprites have rounded top and bottom pieces: first tab = top,
            // last tab in the column = bottom, the ones between use the middle sprite.
            int spriteIndex = row == 0 ? 0 : row == columnCount - 1 ? 4 : 2;
            type.extractRenderState(graphics, tabX, tabY, entry == this.selected, spriteIndex);
            graphics.fakeItem(entry.icon, tabX + (rightColumn ? 6 : 10), tabY + 5);
        }
    }

    private void drawTree(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        this.page = Math.min(this.page, pageCount() - 1);
        graphics.fill(this.contentLeft, this.contentTop, this.contentRight,
            this.contentBottom, 0xFF000000);

        AdvancementWidget root = this.selected.tab.getWidget(this.selected.root.holder());
        if (root == null) {
            return;
        }
        if (this.centerPending) {
            float width = this.contentRight - this.contentLeft;
            float height = this.contentBottom - this.contentTop;
            this.scrollX = width / (2.0F * this.zoom) - root.getX() - 13;
            this.scrollY = height / (2.0F * this.zoom) - root.getY() - 13;
            this.centerPending = false;
        }

        graphics.enableScissor(this.contentLeft, this.contentTop,
            this.contentRight, this.contentBottom);
        graphics.pose().pushMatrix();
        graphics.pose().translate(this.contentLeft, this.contentTop);
        graphics.pose().scale(this.zoom, this.zoom);
        graphics.pose().translate(this.scrollX, this.scrollY);
        drawTreeBackground(graphics);
        root.extractConnectivity(graphics, 0, 0, true);
        root.extractConnectivity(graphics, 0, 0, false);
        root.extractRenderState(graphics, 0, 0);
        graphics.pose().popMatrix();
        graphics.disableScissor();

        if (insideContent(mouseX, mouseY) && !this.dragging) {
            this.hoveredNode = findHovered(mouseX, mouseY);
        }
        if (this.hoveredNode != null) {
            AdvancementWidget widget = this.selected.tab.getWidget(this.hoveredNode.holder());
            if (widget != null) {
                int x = this.contentLeft + Math.round((widget.getX() + this.scrollX) * this.zoom);
                int y = this.contentTop + Math.round((widget.getY() + this.scrollY) * this.zoom);
                int size = Math.max(4, Math.round(26 * this.zoom));
                graphics.outline(x, y, size, size, 0xFFFFFFFF);
            }
        }
    }

    private void drawTreeBackground(GuiGraphicsExtractor graphics) {
        Optional<net.minecraft.core.ClientAsset.ResourceTexture> background = this.selected.display.background();
        if (background.isEmpty()) {
            return;
        }
        try {
            Identifier texture = background.get().texturePath();
            float viewLeft = -this.scrollX;
            float viewTop = -this.scrollY;
            float viewRight = viewLeft + (this.contentRight - this.contentLeft) / this.zoom;
            float viewBottom = viewTop + (this.contentBottom - this.contentTop) / this.zoom;
            int startX = (int) Math.floor(viewLeft / 16.0F) * 16;
            int startY = (int) Math.floor(viewTop / 16.0F) * 16;
            for (int x = startX; x < viewRight; x += 16) {
                for (int y = startY; y < viewBottom; y += 16) {
                    graphics.blit(GuiPipeline.TEXTURED, texture, x, y,
                        0.0F, 0.0F, 16, 16, 16, 16);
                }
            }
        } catch (RuntimeException ignored) {
            // A pack that removed the background texture keeps the dark panel.
        }
    }

    private AdvancementNode findHovered(double mouseX, double mouseY) {
        float treeX = (float) ((mouseX - this.contentLeft) / this.zoom) - this.scrollX;
        float treeY = (float) ((mouseY - this.contentTop) / this.zoom) - this.scrollY;
        List<AdvancementNode> nodes = this.selected.nodes;
        for (int i = nodes.size() - 1; i >= 0; i--) {
            AdvancementNode node = nodes.get(i);
            AdvancementWidget widget = this.selected.tab.getWidget(node.holder());
            if (widget == null) {
                continue;
            }
            Optional<DisplayInfo> display = node.advancement().display();
            if (display.isEmpty()) {
                continue;
            }
            AdvancementProgress value = this.progress.get(node.holder());
            if (display.get().hidden() && (value == null || !value.isDone())) {
                continue;
            }
            if (treeX >= widget.getX() && treeX <= widget.getX() + 26
                && treeY >= widget.getY() && treeY <= widget.getY() + 26) {
                return node;
            }
        }
        return null;
    }

    private void drawEmpty(GuiGraphicsExtractor graphics) {
        graphics.fill(this.contentLeft, this.contentTop, this.contentRight,
            this.contentBottom, 0xFF000000);
        String empty = Component.translatable("advancements.empty").getString();
        String sad = Component.translatable("advancements.sad_label").getString();
        int midX = this.contentLeft + INSIDE_WIDTH / 2;
        int middle = (this.contentTop + this.contentBottom) / 2;
        graphics.text(this.font, empty, midX - this.font.width(empty) / 2,
            middle - 10, 0xFFFFFFFF, false);
        graphics.text(this.font, sad, midX - this.font.width(sad) / 2,
            this.contentBottom - 12, 0xFFFFFFFF, false);
    }

    private List<FormattedCharSequence> tooltipLines(AdvancementNode node) {
        List<FormattedCharSequence> lines = new ArrayList<>();
        Optional<DisplayInfo> display = node.advancement().display();
        if (display.isEmpty()) {
            return lines;
        }
        DisplayInfo info = display.get();
        MutableComponent title = Component.empty().append(info.title());
        lines.add(title.withStyle(Style.EMPTY.withColor(info.type().getChatColor()))
            .getVisualOrderText());
        lines.addAll(this.font.split(info.description(), 190));

        AdvancementProgress value = this.progress.get(node.holder());
        if (value == null) {
            return lines;
        }
        if (value.isDone()) {
            lines.add(Component.literal("Complete").withStyle(ChatFormatting.GREEN)
                .getVisualOrderText());
            return lines;
        }
        Component progressText = value.getProgressText();
        if (progressText != null) {
            lines.add(progressText.getVisualOrderText());
        }
        AdvancementRequirements requirements = node.advancement().requirements();
        Set<String> names = requirements.names();
        // One criterion is already described by the progress text, for example 0/1.
        if (!VBVAdvancements.showCriteria || names.size() <= 1) {
            return lines;
        }
        if (VBVAdvancements.criteriaOnShift && !this.minecraft.hasShiftDown()) {
            lines.add(Component.literal("Hold Shift for requirements")
                .withStyle(ChatFormatting.DARK_GRAY).getVisualOrderText());
            return lines;
        }

        int shown = 0;
        int remaining = 0;
        for (String name : names) {
            if (shown >= 8) {
                remaining++;
                continue;
            }
            CriterionProgress criterion = value.getCriterion(name);
            boolean done = criterion != null && criterion.isDone();
            MutableComponent line = Component.literal(done ? " + " : " x ")
                .withStyle(done ? ChatFormatting.GREEN : ChatFormatting.DARK_RED);
            line.append(criterionName(node.holder(), name).withStyle(ChatFormatting.WHITE));
            lines.add(line.getVisualOrderText());
            shown++;
        }
        if (remaining > 0) {
            lines.add(Component.literal("   and " + remaining + " more...")
                .withStyle(ChatFormatting.GRAY).getVisualOrderText());
        }
        return lines;
    }

    /**
     * Turns a criterion name into readable text. A language key can name it; otherwise the
     * criterion id is written with spaces and capital letters. The key order follows the
     * names other advancement displays use: the criterion itself, then a biome, item, block
     * or entity name, so vanilla ids such as {@code minecraft:iron_ore} read well.
     */
    private static MutableComponent criterionName(AdvancementHolder holder, String criterion) {
        String key = criterion.contains(":") ? criterion : holder.id().getNamespace() + "." + criterion;
        String dotted = key.replace(':', '.');
        String[] candidates = {
            dotted,
            "betteradvancements.criterion." + holder.id() + "." + criterion,
            "biome." + dotted, "item." + dotted, "block." + dotted, "entity." + dotted
        };
        Language language = Language.getInstance();
        for (String candidate : candidates) {
            if (language.has(candidate)) {
                return Component.translatable(candidate);
            }
        }
        String pretty = criterion;
        int slash = pretty.lastIndexOf('/');
        if (slash >= 0) {
            pretty = pretty.substring(slash + 1);
        }
        int colon = pretty.lastIndexOf(':');
        if (colon >= 0) {
            pretty = pretty.substring(colon + 1);
        }
        String[] words = pretty.split("_");
        StringBuilder text = new StringBuilder(pretty.length());
        for (String word : words) {
            if (word.isEmpty()) continue;
            if (text.length() > 0) text.append(' ');
            text.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
        }
        return Component.literal(text.length() == 0 ? criterion : text.toString());
    }

    private static final class TabEntry {
        final AdvancementNode root;
        final DisplayInfo display;
        final ItemStack icon;
        final AdvancementTab tab;
        final List<AdvancementNode> nodes = new ArrayList<>();

        TabEntry(AdvancementNode root, DisplayInfo display, AdvancementTab tab) {
            this.root = root;
            this.display = display;
            this.tab = tab;
            this.icon = display.icon().create();
            this.nodes.add(root);
        }
    }
}

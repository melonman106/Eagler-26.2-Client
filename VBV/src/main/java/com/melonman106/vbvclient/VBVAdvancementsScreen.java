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
import net.minecraft.advancements.AdvancementType;
import net.minecraft.advancements.CriterionProgress;
import net.minecraft.advancements.DisplayInfo;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.advancements.AdvancementTab;
import net.minecraft.client.gui.screens.advancements.AdvancementTabType;
import net.minecraft.client.gui.screens.advancements.AdvancementWidget;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.multiplayer.ClientAdvancements;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.locale.Language;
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
 * <p>The window fills the screen with a side tab column on each edge, and the tree can be
 * dragged, scrolled and zoomed (Ctrl + wheel). An advancement tooltip lists its requirements,
 * with a green tick for each obtained criterion, when it has more than one requirement. Tabs
 * keep their own scroll position, can be sorted by name, and a mouse wheel moves through long
 * tab rows on small screens. The tree widgets, their layout, connector lines and progress
 * frames come from the game's own {@code AdvancementTab} and {@code AdvancementWidget}, so a
 * resource pack and the server's advancement data are drawn exactly as vanilla would.</p>
 *
 * <p>The Mods page switch opens the vanilla screen instead when this port is turned off.</p>
 */
public final class VBVAdvancementsScreen extends Screen implements ClientAdvancements.Listener {
    private static final int TAB_SIZE = 30;
    private static final int TAB_STRIDE = 30;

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

    private int left;
    private int top;
    private int right;
    private int bottom;
    private int contentLeft;
    private int contentTop;
    private int contentRight;
    private int contentBottom;
    private boolean sideTabs;
    private int tabRows;
    private int pageSize;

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
        this.opened = true;
    }

    // ------------------------------------------------------------- advancement events

    @Override
    public void onAddAdvancementRoot(AdvancementNode root) {
        if (this.tabsByRoot.containsKey(root.holder())) {
            return;
        }
        Optional<DisplayInfo> display = root.advancement().display();
        if (display.isEmpty()) {
            return;
        }
        AdvancementTab tab;
        TabEntry entry;
        try {
            tab = new AdvancementTab(this.minecraft, this.owner,
                AdvancementTabType.LEFT, 0, root, display.get());
            entry = new TabEntry(root, display.get(), tab);
        } catch (RuntimeException ignored) {
            // A broken advancement must not stop the rest of the tree from opening.
            return;
        }
        this.tabs.add(entry);
        this.tabsByRoot.put(root.holder(), entry);
        sortTabs();
        AdvancementProgress known = this.progress.get(root.holder());
        if (known != null) {
            AdvancementWidget widget = tab.getWidget(root.holder());
            if (widget != null) {
                widget.setProgress(known);
            }
        }
        // During init the client restores its own tab, so do not pick one here. After a
        // clear while the screen is open, the first new root takes the empty selection.
        if (this.opened && this.selected == null) {
            select(entry, true);
        }
    }

    @Override
    public void onRemoveAdvancementRoot(AdvancementNode root) {
        TabEntry entry = this.tabsByRoot.remove(root.holder());
        if (entry == null) {
            return;
        }
        this.tabs.remove(entry);
        this.savedScroll.remove(root.holder());
        if (this.selected == entry) {
            this.selected = null;
            this.centerPending = true;
            if (!this.tabs.isEmpty()) {
                select(this.tabs.get(0), true);
            }
        }
    }

    @Override
    public void onAddAdvancementTask(AdvancementNode task) {
        TabEntry entry = this.tabsByRoot.get(task.root().holder());
        if (entry == null || entry.nodes.contains(task)) {
            return;
        }
        if (task.advancement().display().isEmpty()) {
            return;
        }
        try {
            entry.tab.addAdvancement(task);
        } catch (RuntimeException ignored) {
            return;
        }
        entry.nodes.add(task);
        AdvancementProgress known = this.progress.get(task.holder());
        if (known != null) {
            AdvancementWidget widget = entry.tab.getWidget(task.holder());
            if (widget != null) {
                widget.setProgress(known);
            }
        }
    }

    @Override
    public void onRemoveAdvancementTask(AdvancementNode task) {
        // The tree is only rebuilt on a full clear, so there is nothing to remove here.
    }

    @Override
    public void onUpdateAdvancementProgress(AdvancementNode node, AdvancementProgress value) {
        this.progress.put(node.holder(), value);
        TabEntry entry = this.tabsByRoot.get(node.root().holder());
        if (entry != null) {
            AdvancementWidget widget = entry.tab.getWidget(node.holder());
            if (widget != null) {
                widget.setProgress(value);
            }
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
        this.tabs.sort((a, b) -> a.display.getTitle().getString()
            .compareToIgnoreCase(b.display.getTitle().getString()));
    }

    // ------------------------------------------------------------- input

    @Override
    public boolean mouseClicked(MouseButtonEvent click, boolean doubleClick) {
        if (click.button() == 0) {
            layout();
            int pageCount = pageCount();
            if (pageCount > 1) {
                if (inside(click.x(), click.y(), pageLeft(), footerY(), 12, 12)) {
                    this.page = Math.max(0, this.page - 1);
                    return true;
                }
                if (inside(click.x(), click.y(), pageRight(), footerY(), 12, 12)) {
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
        if (event.key() == 82) { // R: put the tree back in the middle at normal size.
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
    public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY,
                                   float partialTick) {
        super.extractRenderState(graphics, mouseX, mouseY, partialTick);
        layout();
        this.hoveredTab = tabAt(mouseX, mouseY);
        this.hoveredNode = null;

        drawWindow(graphics);
        if (this.selected == null) {
            drawEmpty(graphics);
        } else {
            drawTree(graphics, mouseX, mouseY);
        }
        drawTabs(graphics);
        drawHeader(graphics);
        drawFooter(graphics);

        if (this.hoveredTab != null && this.tabs.size() > 1) {
            graphics.setTooltipForNextFrame(this.font, this.hoveredTab.display.getTitle(),
                mouseX, mouseY);
        } else if (this.hoveredNode != null && !this.dragging) {
            graphics.setTooltipForNextFrame(tooltipLines(this.hoveredNode), mouseX, mouseY);
        }
    }

    private void layout() {
        int edge = this.width < 360 || this.height < 240 ? 4 : 12;
        this.left = edge;
        this.top = edge;
        this.right = this.width - edge;
        this.bottom = this.height - edge;
        int header = 20;
        int footer = 14;
        this.contentTop = this.top + header;
        this.contentBottom = Math.max(this.contentTop + 24, this.bottom - footer);
        this.sideTabs = this.width >= 420 && this.contentBottom - this.contentTop >= 190;
        if (this.sideTabs) {
            this.contentLeft = this.left + 36;
            this.contentRight = this.right - 36;
            this.tabRows = Math.max(1, (this.contentBottom - this.contentTop - 4) / TAB_STRIDE);
            this.pageSize = this.tabRows * 2;
        } else {
            this.contentTop += 30;
            this.contentLeft = this.left + 6;
            this.contentRight = this.right - 6;
            this.tabRows = 1;
            this.pageSize = Math.max(1, (this.contentRight - this.contentLeft - 4) / 32);
        }
        int pages = pageCount();
        if (this.page >= pages) {
            this.page = pages - 1;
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

    private int footerY() {
        return this.bottom - 12;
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
        if (this.tabs.isEmpty()) {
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
        if (this.sideTabs) {
            int row = slot % this.tabRows;
            int x = slot < this.tabRows ? this.left + 3 : this.right - TAB_SIZE - 3;
            return new int[] {x, this.contentTop + 2 + row * TAB_STRIDE, TAB_SIZE, TAB_SIZE};
        }
        return new int[] {this.contentLeft + 2 + slot * 32,
            this.contentTop - 28, TAB_SIZE, TAB_SIZE};
    }

    private void drawWindow(GuiGraphicsExtractor graphics) {
        graphics.fill(this.left, this.top, this.right, this.bottom, 0xE8101017);
        graphics.fill(this.left, this.top, this.right, this.top + 20, 0xF01A1A24);
        graphics.fill(this.left, this.top + 19, this.right, this.top + 20, VBVTheme.accent());
        graphics.outline(this.left, this.top, this.right - this.left,
            this.bottom - this.top, 0xFF3D3D4A);
        graphics.fill(this.left, this.bottom - 14, this.right, this.bottom - 13, 0xFF2B2B36);
    }

    private void drawHeader(GuiGraphicsExtractor graphics) {
        String name = this.selected == null ? "Advancements"
            : this.selected.display.getTitle().getString();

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
        String count = done + "/" + total + " complete";
        int countX = this.right - 8 - this.font.width(count);
        String title = VBVUi.fit(this.font, name, Math.max(20, countX - this.left - 16));
        graphics.text(this.font, title, this.left + 8, this.top + 6, 0xFFFFFFFF, true);
        if (total > 0) {
            graphics.text(this.font, count, countX, this.top + 6, 0xFF9A9AA6, false);
        }
    }

    private void drawFooter(GuiGraphicsExtractor graphics) {
        int y = footerY();
        String hint = "Drag to pan - Ctrl+Wheel to zoom - R resets";
        int zoomWidth = this.font.width((int) (this.zoom * 100) + "%");
        int hintSpace = this.width / 2 - 56 - this.left - 8;
        if (hintSpace > 40) {
            graphics.text(this.font, VBVUi.fit(this.font, hint, hintSpace),
                this.left + 8, y, 0xFF7E7E8A, false);
        }
        int pageCount = pageCount();
        if (pageCount > 1) {
            String pageText = (this.page + 1) + "/" + pageCount;
            graphics.text(this.font, "<", pageLeft() + 2, y, 0xFFD0D0D8, false);
            graphics.text(this.font, ">", pageRight() + 2, y, 0xFFD0D0D8, false);
            graphics.text(this.font, pageText,
                this.width / 2 - this.font.width(pageText) / 2, y, 0xFFD0D0D8, false);
        }
        graphics.text(this.font, (int) (this.zoom * 100) + "%",
            this.right - 8 - zoomWidth, y, 0xFF7E7E8A, false);
    }

    private void drawTabs(GuiGraphicsExtractor graphics) {
        if (this.tabs.isEmpty()) {
            return;
        }
        int start = this.page * this.pageSize;
        int end = Math.min(this.tabs.size(), start + this.pageSize);
        for (int slot = 0; slot < end - start; slot++) {
            TabEntry entry = this.tabs.get(start + slot);
            int[] box = tabBounds(slot);
            int x = box[0];
            int y = box[1];
            boolean active = entry == this.selected;
            boolean hover = entry == this.hoveredTab;
            graphics.fill(x, y, x + TAB_SIZE, y + TAB_SIZE,
                active ? 0xFF2A2A3A : hover ? 0xFF222230 : 0xFF16161D);
            int border = active ? VBVTheme.accent() : hover ? 0xFF77778A : 0xFF3A3A46;
            graphics.outline(x, y, TAB_SIZE, TAB_SIZE, border);
            if (active) {
                graphics.fill(x + 2, y + 2, x + 4, y + TAB_SIZE - 2, VBVTheme.accent());
            }
            graphics.fakeItem(entry.icon, x + 7, y + 5);
            int done = 0;
            for (AdvancementNode node : entry.nodes) {
                AdvancementProgress value = this.progress.get(node.holder());
                if (value != null && value.isDone()) done++;
            }
            int total = Math.max(1, entry.nodes.size());
            int bar = (TAB_SIZE - 8) * done / total;
            graphics.fill(x + 4, y + TAB_SIZE - 4, x + TAB_SIZE - 4, y + TAB_SIZE - 3,
                0xFF2A2A32);
            if (bar > 0) {
                graphics.fill(x + 4, y + TAB_SIZE - 4, x + 4 + bar, y + TAB_SIZE - 3,
                    typeColor(entry.display.getType()));
            }
        }
    }

    private void drawTree(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        this.page = Math.min(this.page, pageCount() - 1);
        graphics.fill(this.contentLeft, this.contentTop, this.contentRight,
            this.contentBottom, 0xFF07070B);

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
        drawTreeBackground(graphics);
        graphics.pose().pushMatrix();
        graphics.pose().translate(this.contentLeft, this.contentTop);
        graphics.pose().scale(this.zoom, this.zoom);
        graphics.pose().translate(this.scrollX, this.scrollY);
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
        Optional<?> background = this.selected.display.getBackground();
        if (background.isEmpty()) {
            return;
        }
        try {
            Identifier texture = ((net.minecraft.core.ClientAsset.ResourceTexture) background.get())
                .texturePath();
            int tile = 48;
            int offsetX = Math.floorMod((int) this.scrollX, tile);
            int offsetY = Math.floorMod((int) this.scrollY, tile);
            for (int x = this.contentLeft - tile; x < this.contentRight; x += tile) {
                for (int y = this.contentTop - tile; y < this.contentBottom; y += tile) {
                    graphics.blit(RenderPipelines.GUI_TEXTURED, texture, x + offsetX,
                        y + offsetY, 0.0F, 0.0F, tile, tile, 16, 16);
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
            if (display.get().isHidden() && (value == null || !value.isDone())) {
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
        String empty = Component.translatable("advancements.empty").getString();
        String sad = Component.translatable("advancements.sad_label").getString();
        int middle = (this.contentTop + this.contentBottom) / 2;
        graphics.text(this.font, empty, this.width / 2 - this.font.width(empty) / 2,
            middle - 10, 0xFFFFFFFF, true);
        graphics.text(this.font, sad, this.width / 2 - this.font.width(sad) / 2,
            middle + 4, 0xFF9A9AA6, false);
    }

    private List<FormattedCharSequence> tooltipLines(AdvancementNode node) {
        List<FormattedCharSequence> lines = new ArrayList<>();
        Optional<DisplayInfo> display = node.advancement().display();
        if (display.isEmpty()) {
            return lines;
        }
        DisplayInfo info = display.get();
        MutableComponent title = Component.empty().append(info.getTitle());
        lines.add(title.withStyle(Style.EMPTY.withColor(info.getType().getChatColor()))
            .getVisualOrderText());
        lines.addAll(this.font.split(info.getDescription(), 190));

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

    private static int typeColor(AdvancementType type) {
        if (type == AdvancementType.GOAL) return 0xFF6FA8FF;
        if (type == AdvancementType.CHALLENGE) return 0xFFD98AE8;
        return 0xFFE8C46A;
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
            this.icon = display.getIcon().create();
            this.nodes.add(root);
        }
    }
}

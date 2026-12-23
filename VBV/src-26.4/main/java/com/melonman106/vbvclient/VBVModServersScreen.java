package com.melonman106.vbvclient;

import com.melonman106.vbvclient.mods.ModManifest;
import com.melonman106.vbvclient.mods.ModServerContext;
import com.melonman106.vbvclient.mods.ModServers;
import com.melonman106.vbvclient.mods.ModStore;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.network.chat.Component;

/**
 * Chooses the servers one imported mod may be used on. The rule is saved as soon as it changes and applies at once,
 * because it is only looked at when joining a server (the mods list sent to it) and while playing on one (HUD panels).
 *
 * <p>The rule itself (matching, defaults, limits) is {@link ModServers}, covered by plain-JVM tests; this class only
 * does layout and input. Items and blocks are registered when the game starts, so a rule cannot add or remove them.</p>
 */
public final class VBVModServersScreen extends Screen {
    private static final int ROW = 22;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int DIM = 0xFFAAAAAA;
    private static final int GOOD = 0xFF7FD67F;
    private static final int WARN = 0xFFFFD166;
    private static final int ERROR = 0xFFFF7B7B;

    private final Screen parent;
    private final ModStore store;
    private final ModManifest manifest;

    private ModServers.Rule rule;
    private boolean custom;
    /** One row per server: {display name, address}. Saved servers first, then addresses that are only in the rule. */
    private final List<String[]> entries = new ArrayList<>();
    private int page;
    private String message = "";
    private boolean messageIsError;
    private String typed = "";
    private EditBox addBox;
    private int listTop;
    private int rowsPerPage = 1;

    public VBVModServersScreen(Screen parent, ModStore store, ModManifest manifest) {
        super(Component.literal("Servers for " + manifest.name));
        this.parent = parent;
        this.store = store;
        this.manifest = manifest;
        loadRule();
    }

    // ---- data ----

    private void loadRule() {
        ModServers.Rule stored = store.storedServerRule(manifest.id);
        custom = stored != null;
        rule = stored != null ? stored : ModServers.defaultFor(manifest.multiplayer);
    }

    private void buildEntries() {
        entries.clear();
        try {
            ServerList list = new ServerList(minecraft);
            list.load();
            for (int i = 0; i < list.size(); i++) {
                ServerData data = list.get(i);
                if (data == null || data.ip == null || ModServers.normalise(data.ip).isEmpty()) continue;
                String name = data.name == null || data.name.isBlank() ? data.ip : data.name;
                entries.add(new String[] {name, data.ip});
            }
        } catch (Throwable t) {
            System.err.println("[VBV mods] the saved server list could not be read: " + t);
        }
        for (String address : rule.servers()) {
            boolean listed = false;
            for (String[] entry : entries) {
                if (ModServers.sameServer(address, entry[1])) {
                    listed = true;
                    break;
                }
            }
            if (!listed) entries.add(new String[] {address, address});
        }
    }

    private boolean checked(String[] entry) {
        return rule.mode() == ModServers.Mode.LISTED && ModServers.allowed(rule, entry[1]);
    }

    private int pageCount() {
        return Math.max(1, (entries.size() + rowsPerPage - 1) / rowsPerPage);
    }

    // ---- actions ----

    private void save(ModServers.Rule next) {
        if (next.equals(rule) && custom) return;
        if (!store.setServerRule(manifest.id, next)) {
            message = "The change could not be saved (browser storage may be full or blocked).";
            messageIsError = true;
            return;
        }
        ModServerContext.rulesChanged();
        message = "";
        loadRule();
        buildEntries();
        rebuildWidgets();
    }

    private void setMode(ModServers.Mode mode) {
        if (custom && rule.mode() == mode) return;
        // Going to "Only these servers" keeps the list that was typed or picked before.
        List<String> keep = rule.mode() == ModServers.Mode.LISTED ? rule.servers() : List.of();
        switch (mode) {
            case OFF: save(ModServers.Rule.off()); break;
            case ALL: save(ModServers.Rule.all()); break;
            default: save(ModServers.Rule.listed(keep)); break;
        }
    }

    private void toggle(String[] entry) {
        ModServers.Rule next = rule;
        if (checked(entry)) {
            for (String address : new ArrayList<>(rule.servers())) {
                if (ModServers.sameServer(address, entry[1])) next = next.withoutServer(address);
            }
        } else {
            next = rule.withServer(entry[1]);
        }
        save(next);
    }

    private void addTyped() {
        String clean = ModServers.normalise(typed);
        if (clean.isEmpty()) {
            message = "That is not a server address. Use something like play.example.com or wss://play.example.com.";
            messageIsError = true;
            return;
        }
        if (rule.mode() == ModServers.Mode.LISTED && rule.servers().size() >= ModServers.MAX_SERVERS) {
            message = "The list is full (" + ModServers.MAX_SERVERS + " servers).";
            messageIsError = true;
            return;
        }
        typed = "";
        save(rule.withServer(clean));
    }

    private void useAuthorSetting() {
        if (!store.clearServerRule(manifest.id)) {
            message = "The change could not be saved (browser storage may be full or blocked).";
            messageIsError = true;
            return;
        }
        ModServerContext.rulesChanged();
        message = "";
        loadRule();
        buildEntries();
        rebuildWidgets();
    }

    // ---- layout ----

    @Override
    protected void init() {
        super.init();
        if (entries.isEmpty()) buildEntries();
        int panelW = Math.min(360, width - 16);
        int left = (width - panelW) / 2;

        int modeY = 46;
        int third = (panelW - 8) / 3;
        addRenderableWidget(Button.builder(Component.literal(fit(modeLabel("Off", ModServers.Mode.OFF), third - 8)), button -> setMode(ModServers.Mode.OFF))
            .bounds(left, modeY, third, 20).build());
        addRenderableWidget(Button.builder(Component.literal(fit(modeLabel("Every server", ModServers.Mode.ALL), third - 8)), button -> setMode(ModServers.Mode.ALL))
            .bounds(left + third + 4, modeY, third, 20).build());
        addRenderableWidget(Button.builder(Component.literal(fit(modeLabel("Only these", ModServers.Mode.LISTED), third - 8)), button -> setMode(ModServers.Mode.LISTED))
            .bounds(left + (third + 4) * 2, modeY, panelW - (third + 4) * 2, 20).build());

        int footerY = height - 28;
        int addY = height - 54;
        listTop = modeY + 38;
        int pagerY = addY - 24;
        rowsPerPage = Math.max(1, (pagerY - listTop - 2) / ROW);
        page = Math.max(0, Math.min(page, pageCount() - 1));

        for (int k = 0; k < rowsPerPage; k++) {
            int index = page * rowsPerPage + k;
            if (index >= entries.size()) break;
            String[] entry = entries.get(index);
            boolean on = checked(entry);
            String label = (on ? "[x] " : "[  ] ") + entry[0] + (entry[0].equals(entry[1]) ? "" : "  (" + entry[1] + ")");
            addRenderableWidget(Button.builder(Component.literal(fit(label, panelW - 12)), button -> toggle(entry))
                .bounds(left, listTop + k * ROW, panelW, 20).build());
        }

        Button previous = addRenderableWidget(Button.builder(Component.literal("<"), button -> {
            page--;
            rebuildWidgets();
        }).bounds(left, pagerY, 24, 20).build());
        Button following = addRenderableWidget(Button.builder(Component.literal(">"), button -> {
            page++;
            rebuildWidgets();
        }).bounds(left + panelW - 24, pagerY, 24, 20).build());
        previous.active = page > 0;
        following.active = page < pageCount() - 1;

        addBox = new EditBox(font, left, addY, panelW - 64, 20, Component.literal("Add a server address"));
        addBox.setMaxLength(ModServers.MAX_ADDRESS);
        addBox.setHint(Component.literal("Add an address, e.g. play.example.com"));
        addBox.setValue(typed);
        addBox.setResponder(value -> typed = value);
        addRenderableWidget(addBox);
        addRenderableWidget(Button.builder(Component.literal("Add"), button -> addTyped())
            .bounds(left + panelW - 60, addY, 60, 20).build());

        Button author = addRenderableWidget(Button.builder(Component.literal("Author's setting"), button -> useAuthorSetting())
            .bounds(left, footerY, (panelW - 4) / 2, 20).build());
        author.active = custom;
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
            .bounds(left + (panelW - 4) / 2 + 4, footerY, panelW - (panelW - 4) / 2 - 4, 20).build());
    }

    private String modeLabel(String text, ModServers.Mode mode) {
        return rule.mode() == mode ? "> " + text + " <" : text;
    }

    private String fit(String text, int maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && font.width(cut + "...") > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "...";
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        int panelW = Math.min(360, width - 16);
        int left = (width - panelW) / 2;
        String title = fit("Servers for " + manifest.name, panelW);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 8, WHITE, true);
        String line = ModServers.describe(rule) + (custom ? " (your setting)" : " (the author's setting)");
        graphics.text(font, fit(line, panelW), left, 24, rule.mode() == ModServers.Mode.LISTED && rule.servers().isEmpty() ? WARN : GOOD, false);
        graphics.text(font, fit("Saved at once. Picking a server below switches to \"Only these\".", panelW), left, 35, DIM, false);

        if (entries.isEmpty()) {
            graphics.text(font, "No saved servers yet. Type an address below.", left, listTop + 4, DIM, false);
        }
        if (pageCount() > 1) {
            String pager = "Page " + (page + 1) + " of " + pageCount();
            graphics.text(font, pager, width / 2 - font.width(pager) / 2, height - 54 - 24 + 6, DIM, false);
        }
        if (!message.isEmpty()) {
            String shown = fit(message, panelW);
            graphics.text(font, shown, left, height - 54 - 36, messageIsError ? ERROR : GOOD, false);
        }
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        int key = event.key();
        if ((key == 257 || key == 335) && addBox != null && addBox.isFocused()) {
            addTyped();
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }
}

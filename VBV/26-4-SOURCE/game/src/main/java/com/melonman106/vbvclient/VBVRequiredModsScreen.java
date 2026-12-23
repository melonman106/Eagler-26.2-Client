package com.melonman106.vbvclient;

import com.melonman106.vbvclient.mods.ModPlatform;
import com.melonman106.vbvclient.mods.ModStore;
import com.melonman106.vbvclient.mods.RequiredMods;
import com.melonman106.vbvclient.mods.ServerModDownload;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Shown when a server says it needs client mods this game does not have. Every required mod is listed with what is
 * missing; nothing is downloaded until the player presses the button. Each download is checked against the SHA-256
 * and size the server sent before it is installed in the same store as an imported mod.
 *
 * <p>Mods are registered once, when the game starts, so installing one cannot make it active in the running session:
 * after a download the screen offers the reload that loads it. Joining the server again then sends the normal mods
 * list, which is what a server checks. The same screen is used by the Imported Mods screen's <b>Pack</b> button for a
 * mod pack opened from the clipboard, with its own heading and a note about the pack instead of a server.</p>
 */
public final class VBVRequiredModsScreen extends Screen {
    private static final int ROW = 30;
    private static final int WHITE = 0xFFFFFFFF;
    private static final int DIM = 0xFFAAAAAA;
    private static final int GOOD = 0xFF7FD67F;
    private static final int WARN = 0xFFFFD166;
    private static final int ERROR = 0xFFFF7B7B;
    private static final int PANEL = 0x66101820;

    private final Screen parent;
    private final RequiredMods.Result required;
    private final String heading;
    private final String trustLine;
    private final List<RequiredMods.Check> checks;
    private final List<RequiredMods.Check> downloads = new ArrayList<>();
    private final List<String> failures = new ArrayList<>();

    private int next;
    private RequiredMods.Check current;
    private boolean downloading;
    private int installed;
    private boolean finished;
    private boolean confirmReload;
    private String status;

    private int page;
    private int rowsPerPage = 1;
    private int listTop = 44;
    private int pagerY;
    private int actionWidth = 100;
    private Button actionButton;

    public VBVRequiredModsScreen(Screen parent, RequiredMods.Result required, List<RequiredMods.Check> checks) {
        this(parent, required, checks, "This server needs mods",
            "Only install packs from servers you trust. The server chose these files.");
    }

    /**
     * The same download/verify/install flow with a caller-supplied heading, used when a player opens a mod pack from
     * the Imported Mods screen (nothing about it came from a server).
     */
    public VBVRequiredModsScreen(Screen parent, RequiredMods.Result required, List<RequiredMods.Check> checks,
                                 String heading, String trustLine) {
        super(Component.literal(heading));
        this.heading = heading;
        this.trustLine = trustLine;
        this.parent = parent;
        this.required = required;
        this.checks = checks;
        for (RequiredMods.Check check : checks) if (check.needsDownload()) downloads.add(check);
        this.status = initialStatus();
    }

    private String initialStatus() {
        if (!downloads.isEmpty()) {
            int count = downloads.size();
            return count + (count == 1 ? " mod is" : " mods are") + " missing or out of date ("
                + kib(RequiredMods.downloadBytes(downloads)) + ").";
        }
        for (RequiredMods.Check check : checks) {
            if (check.state() == RequiredMods.State.NOT_ACTIVE) {
                return "Installed, but not active on this server. Turn the mods on in Imported Mods, or reload the page.";
            }
            if (check.state() == RequiredMods.State.MANUAL) {
                return "Some files have no download URL; install them by hand.";
            }
        }
        return "Everything the server asked for is installed.";
    }

    // ---- actions ----

    private void startDownloads() {
        if (downloading || downloads.isEmpty()) return;
        next = 0;
        installed = 0;
        finished = false;
        confirmReload = false;
        failures.clear();
        startNext();
    }

    private void startNext() {
        current = null;
        while (next < downloads.size()) {
            RequiredMods.Check check = downloads.get(next++);
            current = check;
            ServerModDownload.start(check.entry().url(), check.entry().sha256(), check.entry().size());
            downloading = true;
            status = "Downloading " + check.entry().name() + " (" + (next - 1) + "/" + downloads.size() + ")...";
            refreshButtons();
            return;
        }
        downloading = false;
        finished = true;
        if (!failures.isEmpty()) {
            status = "Installed " + installed + (installed == 1 ? " mod" : " mods") + "; " + failures.size()
                + (failures.size() == 1 ? " download failed. " : " downloads failed. ") + "See the game log.";
        } else if (installed > 0) {
            status = "Installed " + installed + (installed == 1 ? " mod" : " mods") + ". Reload the page to use them.";
        }
        refreshButtons();
    }

    private void finishDownload(byte[] data) {
        if (data == null) {
            failed(current, "the download could not be read");
            return;
        }
        ModStore store = ModPlatform.store();
        if (store == null) {
            failed(current, "mod storage is not available in this browser session");
            return;
        }
        try {
            // The id is checked inside the store before anything is written: a file that calls itself something else
            // cannot take the place of the row the player confirmed.
            ModStore.InstallResult result = store.install(data, current.entry().id());
            if (result == null) {
                failed(current, "the mod was not accepted");
            } else if (!result.ok()) {
                failed(current, String.join(" ", result.problems()));
            } else if (!current.entry().id().equals(result.id())) {
                failed(current, "the installed file calls itself \"" + result.id() + "\"");
            } else {
                VBVInstances.addImported(result.id());
                installed++;
            }
        } catch (Throwable t) {
            failed(current, String.valueOf(t));
        }
    }

    private void failed(RequiredMods.Check check, String reason) {
        String text = check.entry().name() + ": " + (reason == null || reason.isEmpty() ? "download failed" : reason);
        failures.add(text);
        System.err.println("[VBV mods] required mod " + text);
    }

    private void reload() {
        if (!confirmReload) {
            confirmReload = true;
            refreshButtons();
            return;
        }
        ModPlatform.reloadPage();
    }

    // ---- screen ----

    @Override
    protected void init() {
        super.init();
        int panelW = Math.min(420, width - 16);
        int left = (width - panelW) / 2;
        int footerY = height - 26;
        int statusY = footerY - 14;
        pagerY = statusY - 24;
        listTop = 44;
        rowsPerPage = Math.max(1, (pagerY - listTop - 2) / ROW);
        page = Math.max(0, Math.min(page, pageCount() - 1));

        int pages = pageCount();
        if (pages > 1) {
            Button previous = addRenderableWidget(Button.builder(Component.literal("<"), button -> {
                if (page > 0) {
                    page--;
                    rebuildWidgets();
                }
            }).bounds(left, pagerY, 24, 20).build());
            Button following = addRenderableWidget(Button.builder(Component.literal(">"), button -> {
                if (page < pages - 1) {
                    page++;
                    rebuildWidgets();
                }
            }).bounds(left + panelW - 24, pagerY, 24, 20).build());
            previous.active = page > 0;
            following.active = page < pages - 1;
        }

        actionWidth = (panelW - 4) / 2;
        actionButton = addRenderableWidget(Button.builder(Component.literal("Download"), button -> {
            if (finished && installed > 0) reload();
            else startDownloads();
        }).bounds(left, footerY, actionWidth, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Back"), button -> onClose())
            .bounds(left + actionWidth + 4, footerY, panelW - actionWidth - 4, 20).build());
        refreshButtons();
    }

    private void refreshButtons() {
        if (actionButton == null) return;
        String label;
        boolean active;
        if (finished && installed > 0) {
            label = confirmReload ? "Sure? Unsaved play is lost" : "Reload page";
            active = true;
        } else if (downloading) {
            label = "Downloading...";
            active = false;
        } else if (finished && !failures.isEmpty()) {
            label = "Failed (" + failures.size() + ")";
            active = false;
        } else {
            label = "Download and install (" + downloads.size() + ")";
            active = !downloads.isEmpty();
        }
        actionButton.setMessage(Component.literal(fit(label, actionWidth - 8)));
        actionButton.active = active;
    }

    @Override
    public void tick() {
        super.tick();
        if (!downloading || current == null) return;
        ServerModDownload.State state = ServerModDownload.state();
        if (state == ServerModDownload.State.DOWNLOADING) {
            status = "Downloading " + current.entry().name() + " (" + ServerModDownload.progress() + "%)...";
            return;
        }
        if (state == ServerModDownload.State.DONE) {
            byte[] data = ServerModDownload.take();
            finishDownload(data);
            startNext();
            return;
        }
        if (state == ServerModDownload.State.ERROR) {
            failed(current, ServerModDownload.error());
            ServerModDownload.reset();
            startNext();
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics) {
        int mouseX = graphics.mouseX();
        int mouseY = graphics.mouseY();
        float partialTick = graphics.partialTicks();
        super.extractRenderState(graphics);
        int panelW = Math.min(420, width - 16);
        int left = (width - panelW) / 2;
        String title = fit(heading, panelW);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 8, WHITE, true);
        String message = required.message().isEmpty() ? "The server asks for these client mods:" : required.message();
        graphics.text(font, fit(message, panelW), left, 22, DIM, false);
        graphics.text(font, fit(trustLine, panelW), left, 32, DIM, false);

        for (int k = 0; k < rowsPerPage; k++) {
            int index = page * rowsPerPage + k;
            if (index >= checks.size()) break;
            RequiredMods.Check check = checks.get(index);
            int y = listTop + k * ROW;
            graphics.fill(left, y, left + panelW, y + ROW - 3, PANEL);
            graphics.text(font, fit(check.entry().name() + "  (" + check.entry().id() + ")", panelW - 12), left + 6, y + 4, WHITE, true);
            String line = switch (check.state()) {
                case PRESENT -> "Ready (" + check.installedVersion() + ").";
                case MISSING -> "Not installed (" + kib(check.entry().size()) + " from "
                    + RequiredMods.host(check.entry().url()) + ").";
                case OUTDATED, NOT_ACTIVE, MANUAL -> check.detail().isEmpty()
                    ? "Installed, but not usable here." : check.detail();
            };
            graphics.text(font, fit(line, panelW - 12), left + 6, y + 15, color(check.state()), false);
        }

        int statusY = height - 26 - 14;
        graphics.text(font, fit(status, panelW), left, statusY, failures.isEmpty() ? GOOD : ERROR, false);
        int pages = pageCount();
        if (pages > 1) {
            String pager = "Page " + (page + 1) + " of " + pages;
            graphics.text(font, pager, width / 2 - font.width(pager) / 2, pagerY + 6, DIM, false);
        }
    }

    @Override
    public void onClose() {
        VBVNav.open(parent);
    }

    private int pageCount() {
        return Math.max(1, (checks.size() + rowsPerPage - 1) / rowsPerPage);
    }

    private static int color(RequiredMods.State state) {
        return switch (state) {
            case PRESENT -> GOOD;
            case MISSING, OUTDATED, MANUAL -> WARN;
            case NOT_ACTIVE -> ERROR;
        };
    }

    private static String kib(long bytes) {
        return ((bytes + 1023L) / 1024L) + " KiB";
    }

    private String fit(String text, int maxWidth) {
        if (font == null || font.width(text) <= maxWidth) return text;
        String cut = text;
        while (cut.length() > 1 && font.width(cut + "...") > maxWidth) cut = cut.substring(0, cut.length() - 1);
        return cut + "...";
    }
}

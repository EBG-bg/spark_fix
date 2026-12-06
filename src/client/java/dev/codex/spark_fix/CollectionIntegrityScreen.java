package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Checkbox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** Inspects local collection archive files and performs guarded, backup-first integrity repairs. */
final class CollectionIntegrityScreen extends Screen {
    private static final int MAX_REPAIR_BATCH = 64;

    private final Screen parent;
    private final String serverKey;
    private final CollectPlayers collector = CollectPlayers.get();
    private CollectionIntegrity.Report report;
    private CollectionIntegrity.RepairResult lastResult;
    private boolean reportConsumed;
    private final Set<String> selectedIds = new LinkedHashSet<>();
    private final Map<String, CollectionIntegrity.Issue> issueById = new HashMap<>();
    private Map<String, String> playerNames = Map.of();
    private final List<IssueCard> cards = new ArrayList<>();
    private final List<UnresolvedLine> unresolvedLines = new ArrayList<>();
    private boolean allowNetwork;
    private boolean scanning;
    private boolean repairing;
    private int requestId;
    private Button scanBtn, selectAllBtn, clearSelBtn, repairBtn, openBackupBtn;
    private Checkbox allowNetworkBox;
    private Component status = Component.empty();
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private int panelLeft, panelWidth, viewportTop, viewportBottom, maxScroll;
    private double scroll, targetScroll;
    private long lastFrame;
    private boolean draggingScroll;
    private final RightDragSelection dragSelection = new RightDragSelection();

    CollectionIntegrityScreen(Screen parent, String serverKey) {
        super(text("integrity_title"));
        this.parent = parent;
        this.serverKey = serverKey;
    }

    @Override
    protected void init() {
        clearWidgets();
        cards.clear();
        draggingScroll = false;
        dragSelection.reset();
        panelWidth = Math.min(640, Math.max(240, width - 24));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);

        int gap = 4;
        int netW = Math.min(contentWidth / 2, font.width(text("integrity_allow_network")) + Checkbox.getBoxSize(font) + 6);
        int btnsArea = Math.max(1, contentWidth - netW - gap);
        int scanW = Math.max(1, (btnsArea - gap * 2) / 3);
        int selW = Math.max(1, (btnsArea - gap * 2) / 3);
        int clrW = Math.max(1, btnsArea - scanW - selW - gap * 2);

        scanBtn = addRenderableWidget(new SettingsButton(left, 38, scanW, 20,
                text(report == null ? "integrity_scan" : "integrity_rescan"), this::runScan));
        selectAllBtn = addRenderableWidget(new SettingsButton(left + scanW + gap, 38, selW, 20,
                text("integrity_select_all"), this::selectRepairable));
        selectAllBtn.setTooltip(Tooltip.create(text("drag_select_hint")));
        clearSelBtn = addRenderableWidget(new SettingsButton(left + scanW + selW + gap * 2, 38, clrW, 20,
                text("integrity_clear_selection"), this::clearSelection));
        allowNetworkBox = Checkbox.builder(text("integrity_allow_network"), font)
                .pos(left + contentWidth - netW, 39)
                .maxWidth(netW)
                .selected(allowNetwork)
                .onValueChange((box, value) -> {
                    allowNetwork = value;
                    updateButtons();
                }).build();
        allowNetworkBox.setTooltip(Tooltip.create(text("integrity_allow_network_hint")));
        addRenderableWidget(allowNetworkBox);

        viewportTop = 86;
        viewportBottom = Math.max(viewportTop + 24, height - 42);
        int footerY = height - 30;
        int fGap = 6;
        int repairW = Math.max(1, Math.min(160, (contentWidth - fGap * 2) / 2));
        int backW = Math.max(1, Math.min(92, (contentWidth - repairW - fGap * 2) / 2));
        int backupW = Math.max(1, contentWidth - repairW - backW - fGap * 2);
        repairBtn = addRenderableWidget(new SettingsButton(left, footerY, repairW, 20,
                text("integrity_repair_selected", selectedIds.size()), this::requestRepair));
        openBackupBtn = addRenderableWidget(new SettingsButton(left + repairW + fGap, footerY, backupW, 20,
                text("integrity_open_backup"), this::openBackupDir));
        addRenderableWidget(new SettingsButton(left + contentWidth - backW, footerY, backW, 20,
                CommonComponents.GUI_BACK, this::onClose));

        indexPlayerNames();
        rebuildCards();
        updateButtons();
        if (report == null && !scanning) {
            runScan();
        }
    }

    @Override
    protected void repositionElements() {
        rebuildWidgets();
    }

    private void indexPlayerNames() {
        var map = new HashMap<String, String>();
        for (var view : collector.views()) {
            String display = CollectedDisplayText.label(view.displayName()).getString();
            String label = !view.names().mainNames().isEmpty() && !view.player().name().isBlank()
                    ? display + " (" + view.player().name() + ")"
                    : !view.player().name().isBlank() ? view.player().name() : display;
            if (!label.isBlank()) map.put(view.player().key(), label);
            if (view.headOwner() != null && !view.headOwner().name().isBlank()) {
                map.put(view.headOwner().key(), view.headOwner().name());
            }
        }
        playerNames = map;
    }

    private void runScan() {
        if (scanning || repairing) return;
        indexPlayerNames();
        int generation = ++requestId;
        scanning = true;
        lastResult = null;
        unresolvedLines.clear();
        selectedIds.clear();
        reportConsumed = false;
        status = text("integrity_scanning");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.inspectCollection(serverKey).whenComplete((rep, error) -> minecraft.execute(() -> {
            if (generation != requestId || minecraft.gui.screen() != this) return;
            scanning = false;
            if (error != null) {
                report = null;
                issueById.clear();
                status = text("integrity_scan_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                report = rep;
                issueById.clear();
                int repairableCount = 0;
                if (report != null) {
                    for (var issue : report.issues()) {
                        issueById.put(issue.id(), issue);
                        if (issue.repairable()) repairableCount++;
                    }
                }
                if (report == null || report.issues().isEmpty()) {
                    int checked = report == null ? 0 : report.filesChecked();
                    status = text("integrity_empty_hint", checked);
                    statusColor = IntegrationSettingsStyle.SUCCESS;
                } else {
                    status = text("integrity_summary", report.filesChecked(), report.issues().size(), repairableCount);
                    statusColor = IntegrationSettingsStyle.WARNING;
                }
            }
            targetScroll = scroll = 0;
            rebuildCards();
            updateButtons();
        }));
    }

    private void selectRepairable() {
        if (report == null || reportConsumed || scanning || repairing) return;
        selectedIds.clear();
        for (var issue : report.issues()) {
            if (!issue.repairable()) continue;
            if (selectedIds.size() >= MAX_REPAIR_BATCH) break;
            selectedIds.add(issue.id());
        }
        if (selectedIds.size() == MAX_REPAIR_BATCH) {
            status = text("integrity_batch_capped", MAX_REPAIR_BATCH);
            statusColor = IntegrationSettingsStyle.WARNING;
        }
        rebuildCards();
        updateButtons();
    }

    private void clearSelection() {
        selectedIds.clear();
        rebuildCards();
        updateButtons();
    }

    private void toggleIssue(CollectionIntegrity.Issue issue) {
        if (!issue.repairable() || reportConsumed || scanning || repairing) return;
        if (selectedIds.contains(issue.id())) {
            selectedIds.remove(issue.id());
        } else {
            if (selectedIds.size() >= MAX_REPAIR_BATCH) {
                status = text("integrity_batch_capped", MAX_REPAIR_BATCH);
                statusColor = IntegrationSettingsStyle.WARNING;
                return;
            }
            selectedIds.add(issue.id());
        }
        rebuildCards();
        updateButtons();
    }

    private void requestRepair() {
        if (report == null || reportConsumed || selectedIds.isEmpty() || scanning || repairing) return;
        long downloadCount = selectedIds.stream()
                .map(issueById::get)
                .filter(i -> i != null && i.requiresDownload())
                .count();
        if (allowNetwork && downloadCount > 0) {
            minecraft.setScreenAndShow(new ConfirmScreen(confirmed -> {
                minecraft.setScreenAndShow(this);
                if (confirmed) executeRepair();
            }, text("integrity_download_confirm_title"), text("integrity_download_confirm_msg", downloadCount)));
            return;
        }
        executeRepair();
    }

    private void executeRepair() {
        if (report == null || reportConsumed || selectedIds.isEmpty() || scanning || repairing) return;
        int generation = ++requestId;
        repairing = true;
        String token = report.token();
        Set<String> batch = Set.copyOf(selectedIds);
        boolean net = allowNetwork;
        status = text("integrity_repairing", batch.size());
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.repairCollection(serverKey, token, batch, net).whenComplete((result, error) -> minecraft.execute(() -> {
            if (generation != requestId || minecraft.gui.screen() != this) return;
            repairing = false;
            if (error != null) {
                String code = BackendOperations.errorCode(error);
                status = text("integrity_repair_failed", BackendOperationText.errorText(code));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                if ("INTEGRITY_REPORT_EXPIRED".equalsIgnoreCase(code)
                        || "INTEGRITY_REPORT_STALE".equalsIgnoreCase(code)) {
                    reportConsumed = true;
                    selectedIds.clear();
                }
            } else if (result != null) {
                lastResult = result;
                unresolvedLines.clear();
                for (String raw : result.unresolved()) {
                    unresolvedLines.add(parseUnresolved(raw));
                }
                if (result.rescanRequired()) {
                    reportConsumed = true;
                    selectedIds.clear();
                }
                if (!result.changedPaths().isEmpty() && !result.unresolved().isEmpty() && result.repaired() == 0) {
                    status = text("integrity_result_restore_failed", result.changedPaths().size());
                    statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                    for (String path : result.changedPaths()) unresolvedLines.add(new UnresolvedLine(path,
                            BackendOperationText.errorText("INTEGRITY_ROLLBACK_FAILED")));
                } else if (result.repaired() == 0 && result.rescanRequired()
                        && result.unresolved().stream().anyMatch(item -> item.endsWith(":INTEGRITY_REPORT_STALE"))) {
                    status = text("integrity_repair_failed", BackendOperationText.errorText("INTEGRITY_REPORT_STALE"));
                    statusColor = IntegrationSettingsStyle.WARNING;
                } else if (result.repaired() == 0 && result.rescanRequired() && !result.unresolved().isEmpty()) {
                    status = text("integrity_result_rolled_back");
                    statusColor = IntegrationSettingsStyle.WARNING;
                } else if (result.unresolved().isEmpty()) {
                    status = text("integrity_result_ok", result.repaired());
                    statusColor = IntegrationSettingsStyle.SUCCESS;
                } else {
                    status = text("integrity_result_partial", result.repaired(), result.unresolved().size());
                    statusColor = IntegrationSettingsStyle.WARNING;
                }
            }
            targetScroll = scroll = 0;
            rebuildCards();
            updateButtons();
        }));
    }

    private UnresolvedLine parseUnresolved(String raw) {
        int sep = raw.lastIndexOf(':');
        String id = sep > 0 ? raw.substring(0, sep) : raw;
        String code = sep > 0 && sep + 1 < raw.length() ? raw.substring(sep + 1) : "UNKNOWN";
        var issue = issueById.get(id);
        String label = issue != null ? issue.relativePath() : id;
        return new UnresolvedLine(label, BackendOperationText.errorText(code));
    }

    private void openBackupDir() {
        if (lastResult == null || lastResult.backup() == null) return;
        Path dir = lastResult.backup();
        if (Files.exists(dir)) {
            Util.getPlatform().openPath(dir);
        }
    }

    private void updateButtons() {
        if (scanBtn != null) {
            scanBtn.active = !scanning && !repairing;
            scanBtn.setMessage(text(report == null ? "integrity_scan" : "integrity_rescan"));
        }
        boolean canSelect = report != null && !reportConsumed && !scanning && !repairing
                && report.issues().stream().anyMatch(CollectionIntegrity.Issue::repairable);
        if (selectAllBtn != null) selectAllBtn.active = canSelect;
        if (clearSelBtn != null) clearSelBtn.active = !selectedIds.isEmpty() && !scanning && !repairing;
        if (repairBtn != null) {
            repairBtn.setMessage(text("integrity_repair_selected", selectedIds.size()));
            repairBtn.active = report != null && !reportConsumed && !selectedIds.isEmpty() && !scanning && !repairing;
        }
        if (openBackupBtn != null) {
            boolean hasBackup = lastResult != null && lastResult.backup() != null;
            openBackupBtn.visible = hasBackup;
            openBackupBtn.active = hasBackup;
        }
    }

    private void rebuildCards() {
        dragSelection.reset();
        for (IssueCard c : cards) c.detach();
        cards.clear();
        int contentWidth = Math.max(1, panelWidth - 36);
        int y = 0;
        if (!unresolvedLines.isEmpty()) {
            y += unresolvedBoxHeight() + 8;
        }
        if (report != null) {
            for (var issue : report.issues()) {
                IssueCard card = new IssueCard(issue, y, contentWidth);
                cards.add(card);
                y += card.height + 5;
            }
        }
        int totalHeight = Math.max(0, y - 5);
        maxScroll = Math.max(0, totalHeight - (viewportBottom - viewportTop));
        targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        syncCardButtons();
    }

    private int unresolvedBoxHeight() {
        if (unresolvedLines.isEmpty()) return 0;
        return 24 + unresolvedLines.size() * 13 + (reportConsumed ? 14 : 0);
    }

    private void syncCardButtons() {
        int left = panelLeft + 14;
        int offset = (int) Math.round(scroll);
        for (IssueCard c : cards) c.position(left, viewportTop + c.y - offset);
    }

    @Override
    public boolean mouseScrolled(double mx, double my, double scrollX, double scrollY) {
        if (maxScroll > 0 && my >= viewportTop && my <= viewportBottom) {
            targetScroll = Math.clamp(targetScroll - scrollY * 26.0 * SparkFixConfig.collectionScroll(), 0, maxScroll);
            return true;
        }
        return super.mouseScrolled(mx, my, scrollX, scrollY);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT && canDragSelect()
                && event.y() >= viewportTop && event.y() < viewportBottom) {
            int row = selectionRow(event.x(), event.y());
            if (row >= 0 && cards.get(row).issue.repairable()) {
                dragSelection.begin(row, selectedIds.contains(cards.get(row).issue.id()), System.nanoTime());
                return true;
            }
        }
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && maxScroll > 0) {
            int trackX = panelLeft + panelWidth - 10;
            if (event.x() >= trackX - 3 && event.x() <= trackX + 6
                    && event.y() >= viewportTop && event.y() <= viewportBottom) {
                draggingScroll = true;
                updateScrollFromMouse(event.y());
                return true;
            }
        }
        if (event.y() < viewportTop || event.y() > viewportBottom) {
            for (IssueCard c : cards) if (c.containsWidget(event.x(), event.y())) return false;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT && dragSelection.pending()) {
            paintSelection(event.x(), event.y(), System.nanoTime());
            return true;
        }
        if (draggingScroll) {
            updateScrollFromMouse(event.y());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT && dragSelection.pending()) {
            paintSelection(event.x(), event.y(), System.nanoTime());
            dragSelection.reset();
            return true;
        }
        draggingScroll = false;
        return super.mouseReleased(event);
    }

    private void updateScrollFromMouse(double mouseY) {
        int trackH = Math.max(1, viewportBottom - viewportTop);
        double ratio = Math.clamp((mouseY - viewportTop) / trackH, 0.0, 1.0);
        targetScroll = scroll = ratio * maxScroll;
    }

    private boolean canDragSelect() {
        return minecraft.isWindowActive() && report != null && !reportConsumed && !scanning && !repairing
                && collector.target() != null && serverKey.equals(collector.target().key());
    }

    private int selectionRow(double x, double y) {
        if (x < panelLeft + 14 || x >= panelLeft + panelWidth - 22) return -1;
        double contentY = Math.clamp(y, viewportTop, viewportBottom - 1) - viewportTop + Math.round(scroll);
        for (int i = 0; i < cards.size(); i++) {
            var card = cards.get(i);
            if (contentY >= card.y && contentY < card.y + card.height) return i;
        }
        return -1;
    }

    private void paintSelection(double x, double y, long now) {
        if (!canDragSelect()) { dragSelection.reset(); return; }
        if (dragSelection.update(selectionRow(x, y), now, (index, selected) -> {
            if (index >= cards.size()) return;
            var card = cards.get(index);
            if (!card.issue.repairable()) return;
            if (!selected) selectedIds.remove(card.issue.id());
            else if (selectedIds.size() < MAX_REPAIR_BATCH) selectedIds.add(card.issue.id());
            else if (!selectedIds.contains(card.issue.id())) {
                status = text("integrity_batch_capped", MAX_REPAIR_BATCH);
                statusColor = IntegrationSettingsStyle.WARNING;
            }
            card.selectBtn.setMessage(Component.literal(selectedIds.contains(card.issue.id()) ? "✓" : ""));
        })) updateButtons();
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractBackground(g, mx, my, delta);
        IntegrationSettingsStyle.collectionSheet(g, panelLeft, 8, panelWidth, height - 16);
        IntegrationSettingsStyle.title(g, font, title, panelLeft + 14, 18, panelWidth - 28);
        g.fill(panelLeft + 14, viewportTop - 4, panelLeft + panelWidth - 14, viewportTop - 3, IntegrationSettingsStyle.DIVIDER);
        g.fill(panelLeft + 14, height - 36, panelLeft + panelWidth - 14, height - 35, IntegrationSettingsStyle.DIVIDER);
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        long now = System.nanoTime();
        double elapsed = lastFrame == 0 ? 0 : Math.min(0.1, (now - lastFrame) / 1_000_000_000.0);
        if (lastFrame != 0) {
            double step = Math.min(1.0, (now - lastFrame) / 45_000_000.0);
            scroll += (targetScroll - scroll) * step;
            if (Math.abs(targetScroll - scroll) < 0.25) scroll = targetScroll;
        }
        lastFrame = now;
        syncCardButtons();
        if (dragSelection.pending()) {
            if (!canDragSelect() || !minecraft.isWindowActive()
                    || GLFW.glfwGetMouseButton(minecraft.getWindow().handle(), GLFW.GLFW_MOUSE_BUTTON_RIGHT) != GLFW.GLFW_PRESS) {
                dragSelection.reset();
            } else {
                paintSelection(mx, my, now);
                if (mx >= panelLeft + 14 && mx < panelLeft + panelWidth - 22) {
                    double movement = dragSelection.scrollStep(my, viewportTop, viewportBottom, elapsed);
                    if (movement != 0) { targetScroll = scroll = Math.clamp(scroll + movement, 0, maxScroll); syncCardButtons(); paintSelection(mx, my, now); }
                }
            }
        }

        super.extractRenderState(g, mx, my, delta);

        int textW = panelWidth - 28;
        if (!status.getString().isEmpty()) {
            g.text(font, IntegrationSettingsStyle.fit(font, status.getString(), textW),
                    panelLeft + 14, 62, statusColor, false);
        }
        if (reportConsumed && !scanning && !repairing) {
            g.text(font, IntegrationSettingsStyle.fit(font, text("integrity_rescan_required").getString(), textW),
                    panelLeft + 14, 73, IntegrationSettingsStyle.WARNING, false);
        }

        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 36);
        int offset = (int) Math.round(scroll);
        g.enableScissor(left - 2, viewportTop, left + contentWidth + 4, viewportBottom);
        if (!unresolvedLines.isEmpty()) {
            int boxTop = viewportTop - offset;
            int boxH = unresolvedBoxHeight();
            IntegrationSettingsStyle.roundedRect(g, left, boxTop, contentWidth, boxH, 6, IntegrationSettingsStyle.MODULE_CARD);
            g.fill(left + 2, boxTop + 5, left + 4, boxTop + boxH - 5, IntegrationSettingsStyle.WARNING);
            g.text(font, IntegrationSettingsStyle.fit(font, text("integrity_unresolved_header", unresolvedLines.size()).getString(), contentWidth - 16),
                    left + 10, boxTop + 7, IntegrationSettingsStyle.WARNING, false);
            int ly = boxTop + 21;
            for (var line : unresolvedLines) {
                String msg = line.path() + "  —  " + line.reason().getString();
                g.text(font, IntegrationSettingsStyle.fit(font, msg, contentWidth - 18),
                        left + 10, ly, IntegrationSettingsStyle.SECONDARY, false);
                ly += 13;
            }
            if (reportConsumed) {
                g.text(font, IntegrationSettingsStyle.fit(font, text("integrity_rescan_required").getString(), contentWidth - 18),
                        left + 10, ly, IntegrationSettingsStyle.ACCENT, false);
            }
        }
        if (cards.isEmpty() && !scanning && unresolvedLines.isEmpty()) {
            Component empty = report != null
                    ? text("integrity_empty_hint", report.filesChecked())
                    : text("integrity_not_scanned");
            g.centeredText(font, IntegrationSettingsStyle.fit(font, empty.getString(), contentWidth),
                    panelLeft + panelWidth / 2, viewportTop + 22, IntegrationSettingsStyle.SECONDARY);
        } else {
            for (IssueCard c : cards) {
                int drawY = viewportTop + c.y - offset;
                if (drawY + c.height < viewportTop || drawY > viewportBottom) continue;
                c.render(g, left, drawY, mx, my, delta);
            }
        }
        g.disableScissor();

        if (maxScroll > 0) {
            int trackX = panelLeft + panelWidth - 10;
            int trackH = Math.max(1, viewportBottom - viewportTop);
            int totalH = trackH + maxScroll;
            int thumbH = Math.max(18, trackH * trackH / totalH);
            int thumbY = viewportTop + (int) Math.round((trackH - thumbH) * (scroll / maxScroll));
            g.fill(trackX, viewportTop, trackX + 3, viewportBottom, IntegrationSettingsStyle.SCROLL_TRACK);
            g.fill(trackX, thumbY, trackX + 3, thumbY + thumbH, IntegrationSettingsStyle.SCROLL_THUMB);
        }
    }

    @Override
    public void onClose() {
        dragSelection.reset();
        minecraft.setScreenAndShow(parent);
    }

    @Override public void removed() { dragSelection.reset(); }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    private record UnresolvedLine(String path, Component reason) { }

    private final class IssueCard {
        final CollectionIntegrity.Issue issue;
        final int y, width, height = 42;
        final Button selectBtn;

        IssueCard(CollectionIntegrity.Issue issue, int y, int width) {
            this.issue = issue;
            this.y = y;
            this.width = width;
            boolean selected = selectedIds.contains(issue.id());
            selectBtn = addWidget(new SettingsButton(0, 0, 22, 18,
                    Component.literal(selected ? "✓" : ""), () -> toggleIssue(issue)));
            selectBtn.active = issue.repairable() && !reportConsumed && !scanning && !repairing;
            if (!issue.repairable()) {
                selectBtn.setTooltip(Tooltip.create(text("integrity_unrepairable_hint")));
            }
        }

        void detach() {
            removeWidget(selectBtn);
        }

        void position(int left, int top) {
            int btnY = top + (height - 18) / 2;
            boolean visible = btnY >= viewportTop - 4 && btnY + 18 <= viewportBottom + 4;
            selectBtn.visible = visible;
            selectBtn.setX(left + 8);
            selectBtn.setY(btnY);
        }

        boolean containsWidget(double mx, double my) {
            return selectBtn.visible && selectBtn.isMouseOver(mx, my);
        }

        void render(GuiGraphicsExtractor g, int left, int top, int mx, int my, float delta) {
            boolean selected = selectedIds.contains(issue.id());
            int bg = selected ? IntegrationSettingsStyle.LIST_ROW_SELECTED : IntegrationSettingsStyle.PATCH_ROW;
            IntegrationSettingsStyle.roundedRect(g, left, top, width, height, 6, bg);
            if (selectBtn.visible) selectBtn.extractRenderState(g, mx, my, delta);

            int textX = left + 38;
            int textW = Math.max(1, width - 46);
            String playerName = playerNames.getOrDefault(issue.playerKey(), issue.playerKey());
            String tag = !issue.repairable()
                    ? text("integrity_badge_unrepairable").getString()
                    : issue.requiresDownload()
                    ? text("integrity_badge_network").getString()
                    : text("integrity_badge_local").getString();
            String line1 = BackendOperationText.integrityKindText(issue.kind()).getString()
                    + "  ·  " + playerName + "  ·  " + tag;
            int titleColor = !issue.repairable() ? IntegrationSettingsStyle.MUTED
                    : issue.requiresDownload() ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.TITLE;
            g.text(font, IntegrationSettingsStyle.fit(font, line1, textW), textX, top + 7, titleColor, false);
            g.text(font, IntegrationSettingsStyle.fit(font, issue.relativePath(), textW), textX, top + 21,
                    IntegrationSettingsStyle.SECONDARY, false);
        }
    }
}

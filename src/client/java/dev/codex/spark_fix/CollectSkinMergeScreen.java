// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** Multi-select skin history grouping, representative selection, member inspection, and reversible unmerging. */
final class CollectSkinMergeScreen extends Screen {
    private static final int MERGE_ROW = 0xA5365068;
    private static final int MERGE_ROW_HOVER = 0xC64B6E88;
    private static final int MERGE_ROW_SELECTED = 0xD25581A0;
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final Screen parent;
    private final String serverKey;
    private CollectedPlayerStore.Player player;
    private final Consumer<List<CollectedSkinHistory.Entry>> onUpdated;
    private final CollectPlayers collector = CollectPlayers.get();
    private CollectedPlayerTextures textures;
    private List<CollectedSkinHistory.Entry> entries;
    private final Set<String> selectedKeys = new LinkedHashSet<>();
    private String keepKey;
    private String inspectingKey;
    private List<CollectedSkinHistory.Entry> inspectedMembers = List.of();
    private final List<EntryCard> cards = new ArrayList<>();
    private List<CollectedSkinHistory.Entry> cardSource = List.of();
    private int cardWindowStart = -1, cardWindowEnd = -1;
    private Button mergeBtn, clearSelBtn, refreshBtn, unmergeBtn, exitMembersBtn;
    private Component status = Component.empty();
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private boolean busy;
    private int requestId;
    private int panelLeft, panelWidth, viewportTop, viewportBottom, maxScroll;
    private double scroll, targetScroll;
    private long lastFrame;
    private boolean draggingScroll;
    private final RightDragSelection dragSelection = new RightDragSelection();

    CollectSkinMergeScreen(Screen parent, String serverKey, CollectedPlayerStore.Player player,
                           List<CollectedSkinHistory.Entry> initialEntries,
                           Consumer<List<CollectedSkinHistory.Entry>> onUpdated) {
        super(text("skin_merge_title", player.name().isEmpty() ? player.key() : player.name()));
        this.parent = parent;
        this.serverKey = serverKey;
        this.player = player;
        this.entries = initialEntries == null ? List.of() : List.copyOf(initialEntries);
        this.onUpdated = onUpdated;
    }

    @Override
    protected void init() {
        clearWidgets();
        cards.clear();
        draggingScroll = false;
        dragSelection.reset();
        if (textures == null) textures = new CollectedPlayerTextures(minecraft);
        panelWidth = Math.min(600, Math.max(240, width - 24));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);

        viewportTop = 64;
        viewportBottom = Math.max(viewportTop + 24, height - 42);
        int footerY = height - 30;
        int gap = 6;
        int btnW = Math.max(1, (contentWidth - gap * 3) / 4);

        mergeBtn = addRenderableWidget(new SettingsButton(left, footerY, btnW, 20,
                text("skin_merge_apply", selectedKeys.size()), this::applyMerge));
        mergeBtn.setTooltip(Tooltip.create(text("drag_select_hint")));
        clearSelBtn = addRenderableWidget(new SettingsButton(left + btnW + gap, footerY, btnW, 20,
                text("integrity_clear_selection"), this::clearSelection));
        refreshBtn = addRenderableWidget(new SettingsButton(left + (btnW + gap) * 2, footerY, btnW, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::reloadHistory));

        int halfW = Math.max(1, (contentWidth - gap * 2) / 3);
        unmergeBtn = addRenderableWidget(new SettingsButton(left, footerY, halfW, 20,
                text("skin_merge_unmerge"), this::applyUnmerge));
        unmergeBtn.setTooltip(Tooltip.create(text("skin_merge_unmerge_hint")));
        exitMembersBtn = addRenderableWidget(new SettingsButton(left + halfW + gap, footerY, halfW, 20,
                text("skin_merge_back_list"), this::exitMembersView));

        addRenderableWidget(new SettingsButton(left + contentWidth - btnW, footerY, btnW, 20,
                CommonComponents.GUI_BACK, this::onClose).primary());

        if (status.getString().isEmpty()) {
            status = text("skin_merge_hint");
            statusColor = IntegrationSettingsStyle.SECONDARY;
        }
        rebuildCards();
        updateButtons();
        if (entries.isEmpty()) {
            reloadHistory();
        }
    }

    @Override
    protected void repositionElements() {
        rebuildWidgets();
    }

    private void syncPlayer() {
        var target = collector.target();
        if (target == null || !serverKey.equals(target.key())) return;
        collector.views().stream()
                .filter(v -> v.player().key().equals(player.key()))
                .findFirst()
                .ifPresent(v -> player = v.player());
    }

    private void reloadHistory() {
        if (busy) return;
        int generation = ++requestId;
        busy = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.retryHistory(serverKey, player).whenComplete((list, error) -> minecraft.execute(() -> {
            if (generation != requestId || minecraft.gui.screen() != this) return;
            busy = false;
            syncPlayer();
            if (error != null) {
                status = text("skin_merge_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                applyFreshEntries(list == null ? List.of() : list);
                status = text("skin_merge_hint");
                statusColor = IntegrationSettingsStyle.SECONDARY;
            }
            rebuildCards();
            updateButtons();
        }));
    }

    private void applyFreshEntries(List<CollectedSkinHistory.Entry> updated) {
        entries = List.copyOf(updated);
        retainSelection(selectedKeys, entries);
        if (keepKey != null && !selectedKeys.contains(keepKey)) {
            keepKey = selectedKeys.isEmpty() ? null : selectedKeys.iterator().next();
        }
        if (onUpdated != null) onUpdated.accept(entries);
    }

    static void retainSelection(Set<String> selected, List<CollectedSkinHistory.Entry> entries) {
        if (selected.isEmpty()) return;
        var retained = new HashSet<String>(selected.size());
        for (var entry : entries) {
            String key = entry.markKey();
            if (selected.contains(key)) retained.add(key);
        }
        selected.retainAll(retained);
    }

    private void toggleSelect(CollectedSkinHistory.Entry entry) {
        if (busy) return;
        String key = entry.markKey();
        if (selectedKeys.contains(key)) {
            selectedKeys.remove(key);
            if (Objects.equals(keepKey, key)) {
                keepKey = selectedKeys.isEmpty() ? null : selectedKeys.iterator().next();
            }
        } else {
            selectedKeys.add(key);
            if (keepKey == null) keepKey = key;
        }
        rebuildCards();
        updateButtons();
    }

    private void setKeep(CollectedSkinHistory.Entry entry) {
        if (busy) return;
        String key = entry.markKey();
        selectedKeys.add(key);
        keepKey = key;
        rebuildCards();
        updateButtons();
    }

    private void clearSelection() {
        selectedKeys.clear();
        keepKey = null;
        rebuildCards();
        updateButtons();
    }

    private void applyMerge() {
        if (busy || selectedKeys.size() < 2 || keepKey == null) return;
        int generation = ++requestId;
        busy = true;
        String keep = keepKey;
        List<String> keys = List.copyOf(selectedKeys);
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.mergeSkins(serverKey, player, keep, keys).whenComplete((updated, error) -> minecraft.execute(() -> {
            if (generation != requestId || minecraft.gui.screen() != this) return;
            busy = false;
            syncPlayer();
            if (error != null) {
                String code = BackendOperations.errorCode(error);
                status = text("skin_merge_failed", BackendOperationText.errorText(code));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                if ("SKIN_MERGE_STALE".equalsIgnoreCase(code)) {
                    selectedKeys.clear();
                    keepKey = null;
                    reloadHistory();
                    return;
                }
            } else {
                selectedKeys.clear();
                keepKey = null;
                applyFreshEntries(updated == null ? List.of() : updated);
                status = text("skin_merge_success");
                statusColor = IntegrationSettingsStyle.SUCCESS;
            }
            rebuildCards();
            updateButtons();
        }));
    }

    private void openMembers(CollectedSkinHistory.Entry entry) {
        if (busy) return;
        int generation = ++requestId;
        busy = true;
        String key = entry.markKey();
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.skinMergeMembers(serverKey, player, key).whenComplete((members, error) -> minecraft.execute(() -> {
            if (generation != requestId || minecraft.gui.screen() != this) return;
            busy = false;
            if (error != null) {
                status = text("skin_merge_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                inspectingKey = key;
                inspectedMembers = members == null ? List.of() : List.copyOf(members);
                if (inspectedMembers.size() <= 1) {
                    status = text("skin_merge_members_single");
                    statusColor = IntegrationSettingsStyle.SECONDARY;
                } else {
                    status = text("skin_merge_members_count", inspectedMembers.size());
                    statusColor = IntegrationSettingsStyle.ACCENT;
                }
                targetScroll = scroll = 0;
            }
            rebuildCards();
            updateButtons();
        }));
    }

    private void exitMembersView() {
        inspectingKey = null;
        inspectedMembers = List.of();
        status = text("skin_merge_hint");
        statusColor = IntegrationSettingsStyle.SECONDARY;
        targetScroll = scroll = 0;
        rebuildCards();
        updateButtons();
    }

    private void applyUnmerge() {
        if (busy || inspectingKey == null || inspectedMembers.size() < 2) return;
        int generation = ++requestId;
        busy = true;
        String key = inspectingKey;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.unmergeSkins(serverKey, player, key).whenComplete((updated, error) -> minecraft.execute(() -> {
            if (generation != requestId || minecraft.gui.screen() != this) return;
            busy = false;
            syncPlayer();
            if (error != null) {
                status = text("skin_merge_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                inspectingKey = null;
                inspectedMembers = List.of();
                selectedKeys.clear();
                keepKey = null;
                applyFreshEntries(updated == null ? List.of() : updated);
                status = text("skin_merge_unmerged");
                statusColor = IntegrationSettingsStyle.SUCCESS;
                targetScroll = scroll = 0;
            }
            rebuildCards();
            updateButtons();
        }));
    }

    private void updateButtons() {
        boolean inMembers = inspectingKey != null;
        if (mergeBtn != null) {
            mergeBtn.visible = !inMembers;
            mergeBtn.active = !inMembers && !busy && selectedKeys.size() >= 2 && keepKey != null;
            mergeBtn.setMessage(text("skin_merge_apply", selectedKeys.size()));
        }
        if (clearSelBtn != null) {
            clearSelBtn.visible = !inMembers;
            clearSelBtn.active = !inMembers && !busy && !selectedKeys.isEmpty();
        }
        if (refreshBtn != null) {
            refreshBtn.visible = !inMembers;
            refreshBtn.active = !inMembers && !busy;
        }
        if (unmergeBtn != null) {
            unmergeBtn.visible = inMembers;
            unmergeBtn.active = inMembers && !busy && inspectedMembers.size() >= 2;
        }
        if (exitMembersBtn != null) {
            exitMembersBtn.visible = inMembers;
            exitMembersBtn.active = inMembers && !busy;
        }
    }

    private void rebuildCards() {
        dragSelection.reset();
        for (EntryCard c : cards) c.detach();
        cards.clear();
        cardWindowStart = cardWindowEnd = -1;
        cardSource = inspectingKey != null ? inspectedMembers : entries;
        int totalHeight = Math.max(0, cardSource.size() * (EntryCard.HEIGHT + EntryCard.GAP) - EntryCard.GAP);
        maxScroll = Math.max(0, totalHeight - (viewportBottom - viewportTop));
        targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        syncCardButtons();
    }

    private void syncCardButtons() {
        int step = EntryCard.HEIGHT + EntryCard.GAP;
        int offset = Math.max(0, (int) Math.round(scroll));
        int first = Math.min(cardSource.size(), offset / step);
        int end = Math.min(cardSource.size(),
                (offset + Math.max(1, viewportBottom - viewportTop) + step - 1) / step);
        if (first != cardWindowStart || end != cardWindowEnd) {
            for (EntryCard card : cards) card.detach();
            cards.clear();
            int contentWidth = Math.max(1, panelWidth - 36);
            boolean memberMode = inspectingKey != null;
            for (int i = first; i < end; i++) {
                cards.add(new EntryCard(cardSource.get(i), i, cardSource.size(), memberMode, i * step, contentWidth));
            }
            cardWindowStart = first;
            cardWindowEnd = end;
        }
        int left = panelLeft + 14;
        for (EntryCard c : cards) c.position(left, viewportTop + c.y - offset);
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
            if (row >= 0) {
                dragSelection.begin(row, selectedKeys.contains(cardSource.get(row).markKey()), System.nanoTime());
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
            for (EntryCard c : cards) if (c.containsWidget(event.x(), event.y())) return false;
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
        return minecraft.isWindowActive() && !busy && inspectingKey == null
                && collector.target() != null && serverKey.equals(collector.target().key());
    }

    private int selectionRow(double x, double y) {
        if (x < panelLeft + 14 || x >= panelLeft + panelWidth - 22 || cardSource.isEmpty()) return -1;
        double contentY = Math.clamp(y, viewportTop, viewportBottom - 1) - viewportTop + Math.round(scroll);
        int row = (int) (contentY / (EntryCard.HEIGHT + EntryCard.GAP));
        if (row < 0 || row >= cardSource.size()) return -1;
        return contentY - (double) row * (EntryCard.HEIGHT + EntryCard.GAP) < EntryCard.HEIGHT ? row : -1;
    }

    private void paintSelection(double x, double y, long now) {
        if (!canDragSelect()) { dragSelection.reset(); return; }
        if (dragSelection.update(selectionRow(x, y), now, (index, selected) -> {
            if (index >= cardSource.size()) return;
            String key = cardSource.get(index).markKey();
            if (selected) { selectedKeys.add(key); if (keepKey == null) keepKey = key; }
            else { selectedKeys.remove(key); if (Objects.equals(keepKey, key)) keepKey = selectedKeys.isEmpty() ? null : selectedKeys.iterator().next(); }
        })) {
            for (var card : cards) {
                if (card.selectBtn == null) continue;
                String label = selectedKeys.contains(card.entry.markKey()) ? "✓" : "";
                if (!label.equals(card.selectBtn.getMessage().getString())) card.selectBtn.setMessage(Component.literal(label));
                boolean keep = Objects.equals(keepKey, card.entry.markKey());
                Component keepLabel = text(keep ? "skin_merge_is_keep" : "skin_merge_set_keep");
                if (!keepLabel.equals(card.keepBtn.getMessage())) card.keepBtn.setMessage(keepLabel);
                card.keepBtn.active = !busy && !keep;
            }
            updateButtons();
        }
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractBackground(g, mx, my, delta);
        IntegrationSettingsStyle.sheet(g, panelLeft, 8, panelWidth, height - 16);
        IntegrationSettingsStyle.heading(g, font, title, panelLeft + 14, 18, panelWidth - 28, IntegrationSettingsStyle.Glyph.LAYERS);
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
        // Vanilla only guarantees left-button drag forwarding. Sample right-drag
        // coordinates here too, so the gesture works without releasing/re-pressing.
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

        if (!status.getString().isEmpty()) {
            g.text(font, IntegrationSettingsStyle.fit(font, status.getString(), panelWidth - 28),
                    panelLeft + 14, 42, statusColor, false);
        }

        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 36);
        g.enableScissor(left - 2, viewportTop, left + contentWidth + 4, viewportBottom);
        if (cards.isEmpty() && !busy) {
            g.centeredText(font, IntegrationSettingsStyle.fit(font, text("history_empty").getString(), contentWidth),
                    panelLeft + panelWidth / 2, viewportTop + 20, IntegrationSettingsStyle.SECONDARY);
        } else {
            for (EntryCard c : cards) {
                int drawY = viewportTop + c.y - (int) Math.round(scroll);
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
        minecraft.setScreenAndShow(parent);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    public void removed() {
        dragSelection.reset();
        if (textures != null) textures.clear();
    }

    private final class EntryCard {
        static final int HEIGHT = 46, GAP = 5;
        final CollectedSkinHistory.Entry entry;
        final int index, total, y, width, height = HEIGHT;
        final boolean memberMode;
        final Button selectBtn, keepBtn, membersBtn;

        EntryCard(CollectedSkinHistory.Entry entry, int index, int total, boolean memberMode, int y, int width) {
            this.entry = entry;
            this.index = index;
            this.total = total;
            this.memberMode = memberMode;
            this.y = y;
            this.width = width;
            if (!memberMode) {
                boolean selected = selectedKeys.contains(entry.markKey());
                boolean isKeep = Objects.equals(keepKey, entry.markKey());
                selectBtn = addWidget(new SettingsButton(0, 0, 22, 18,
                        Component.literal(selected ? "✓" : ""), () -> toggleSelect(entry)));
                selectBtn.active = !busy;
                int keepW = Math.min(72, Math.max(52, font.width(text(isKeep ? "skin_merge_is_keep" : "skin_merge_set_keep")) + 10));
                keepBtn = addWidget(new SettingsButton(0, 0, keepW, 18,
                        text(isKeep ? "skin_merge_is_keep" : "skin_merge_set_keep"), () -> setKeep(entry)));
                keepBtn.active = !busy && !isKeep;
                int memW = Math.min(72, Math.max(52, font.width(text("skin_merge_members")) + 10));
                membersBtn = addWidget(new SettingsButton(0, 0, memW, 18,
                        text("skin_merge_members"), () -> openMembers(entry)));
                membersBtn.active = !busy;
            } else {
                selectBtn = null;
                keepBtn = null;
                membersBtn = null;
            }
        }

        void detach() {
            if (selectBtn != null) removeWidget(selectBtn);
            if (keepBtn != null) removeWidget(keepBtn);
            if (membersBtn != null) removeWidget(membersBtn);
        }

        void position(int left, int top) {
            if (memberMode) return;
            int btnY = top + (height - 18) / 2;
            boolean visible = btnY >= viewportTop - 4 && btnY + 18 <= viewportBottom + 4;
            selectBtn.visible = visible;
            selectBtn.setX(left + 8);
            selectBtn.setY(btnY);
            int rightX = left + width - 8;
            membersBtn.visible = visible;
            membersBtn.setX(rightX - membersBtn.getWidth());
            membersBtn.setY(btnY);
            rightX -= membersBtn.getWidth() + 4;
            keepBtn.visible = visible;
            keepBtn.setX(rightX - keepBtn.getWidth());
            keepBtn.setY(btnY);
        }

        boolean containsWidget(double mx, double my) {
            return (selectBtn != null && selectBtn.visible && selectBtn.isMouseOver(mx, my))
                    || (keepBtn != null && keepBtn.visible && keepBtn.isMouseOver(mx, my))
                    || (membersBtn != null && membersBtn.visible && membersBtn.isMouseOver(mx, my));
        }

        void render(GuiGraphicsExtractor g, int left, int top, int mx, int my, float delta) {
            boolean selected = !memberMode && selectedKeys.contains(entry.markKey());
            boolean isKeep = !memberMode && Objects.equals(keepKey, entry.markKey());
            boolean hovered = mx >= left && mx < left + width && my >= top && my < top + height;
            int bg = selected ? MERGE_ROW_SELECTED : hovered ? MERGE_ROW_HOVER : MERGE_ROW;
            IntegrationSettingsStyle.roundedRect(g, left, top, width, height, 6, bg);
            if (isKeep) {
                g.fill(left + 2, top + 6, left + 4, top + height - 6, IntegrationSettingsStyle.ACCENT);
            }
            int avatarX = memberMode ? left + 8 : left + 36;
            int avatarY = top + 9;
            int avatarSize = 28;
            var skinPreview = entry.skin() == null ? null : new CollectedPlayerStore.Preview(entry.skin(), entry.firstSeen());
            var portrait = new CollectPlayers.ModulePortrait(skinPreview, entry.preview());
            if (!textures.drawLayeredHead(g, portrait, avatarX, avatarY, avatarSize)) {
                textures.drawPortrait(g, entry.preview(), avatarX, avatarY, avatarSize);
            }
            var mark = player.skinMark(entry.markKey());
            if (mark != null) {
                CollectionSkinTile.badge(g, avatarX + avatarSize - 7, avatarY + avatarSize - 7, mark);
            }

            int textX = avatarX + avatarSize + 8;
            int rightReserve = memberMode ? 10 : (keepBtn.getWidth() + membersBtn.getWidth() + 18);
            int textW = Math.max(1, width - (textX - left) - rightReserve);

            String kind = text("history_" + entry.kind(), index + 1, total).getString();
            if (isKeep) kind += "  ·  " + text("skin_merge_is_keep").getString();
            g.text(font, IntegrationSettingsStyle.fit(font, kind, textW), textX, top + 9,
                    IntegrationSettingsStyle.TITLE, false);

            String markKey = mark == CollectedPlayerStore.SkinMark.STAMPED ? "skin_mark_stamped"
                    : mark == CollectedPlayerStore.SkinMark.IGNORED ? "skin_mark_ignored" : "skin_mark_none";
            String meta = DATE_FMT.format(Instant.ofEpochMilli(entry.firstSeen()))
                    + "  ·  " + text(markKey).getString();
            g.text(font, IntegrationSettingsStyle.fit(font, meta, textW), textX, top + 24,
                    IntegrationSettingsStyle.SECONDARY, false);

            if (selectBtn != null && selectBtn.visible) selectBtn.extractRenderState(g, mx, my, delta);
            if (keepBtn != null && keepBtn.visible) keepBtn.extractRenderState(g, mx, my, delta);
            if (membersBtn != null && membersBtn.visible) membersBtn.extractRenderState(g, mx, my, delta);
        }
    }
}

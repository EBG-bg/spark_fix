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
import net.minecraft.util.FormattedCharSequence;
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
final class CollectSkinMergeScreen extends ThemedScreen {
    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final Screen parent;
    private final String serverKey;
    private CollectedPlayerStore.Player player;
    private IntegrationSettingsStyle.Initial fallback;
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
    private int cardOffset = -1;
    private final Component keepLabel = text("skin_merge_is_keep");
    private final Component chooseLabel = text("skin_merge_set_keep");
    private final Component membersLabel = text("skin_merge_members");
    private int keepWidth, membersWidth;
    private String statusLine, emptyLabel;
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
        super(text("skin_merge_title", player.name().isEmpty() ? player.key() : player.name()), parent);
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

        keepWidth = Math.clamp(Math.max(font.width(keepLabel), font.width(chooseLabel)) + 10, 52, 72);
        membersWidth = Math.clamp(font.width(membersLabel) + 10, 52, 72);
        emptyLabel = IntegrationSettingsStyle.fit(font, text("history_empty").getString(), Math.max(1, panelWidth - 36));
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
        var row = collector.findView(player.key());
        if (row != null) player = row.player();
    }

    private void reloadHistory() {
        if (busy) return;
        int generation = ++requestId;
        busy = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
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
        updateButtons();
    }

    private void setKeep(CollectedSkinHistory.Entry entry) {
        if (busy) return;
        String key = entry.markKey();
        selectedKeys.add(key);
        keepKey = key;
        updateButtons();
    }

    private void clearSelection() {
        selectedKeys.clear();
        keepKey = null;
        updateButtons();
    }

    private void applyMerge() {
        if (busy || selectedKeys.size() < 2 || keepKey == null) return;
        int generation = ++requestId;
        busy = true;
        String keep = keepKey;
        List<String> keys = List.copyOf(selectedKeys);
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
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
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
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
                    statusColor = IntegrationSettingsStyle.ACCENT_INK;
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
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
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
        statusLine = IntegrationSettingsStyle.fit(font, status.getString(), panelWidth - 28);
        for (EntryCard card : cards) card.updateSelection();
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
        cardOffset = -1;
        cardSource = inspectingKey != null ? inspectedMembers : entries;
        fallback = IntegrationSettingsStyle.Initial.of(player.key(), player.name());
        int totalHeight = Math.max(0, cardSource.size() * (EntryCard.HEIGHT + EntryCard.GAP) - EntryCard.GAP);
        maxScroll = Math.max(0, totalHeight - (viewportBottom - viewportTop));
        targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        syncCardButtons();
    }

    private void syncCardButtons() {
        int step = EntryCard.HEIGHT + EntryCard.GAP;
        int offset = Math.max(0, (int) Math.round(scroll));
        if (offset == cardOffset) return;
        cardOffset = offset;
        int first = Math.min(cardSource.size(), offset / step);
        int end = Math.min(cardSource.size(),
                (offset + Math.max(1, viewportBottom - viewportTop) + step - 1) / step);
        // Keep the overlap so scrolling one row only creates one new set of widgets.
        while (!cards.isEmpty() && cards.getFirst().index < first) cards.removeFirst().detach();
        while (!cards.isEmpty() && cards.getLast().index >= end) cards.removeLast().detach();
        while (!cards.isEmpty() && cards.getFirst().index > first) cards.addFirst(new EntryCard(cards.getFirst().index - 1));
        for (int i = first + cards.size(); i < end; i++) cards.add(new EntryCard(i));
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

        if (!statusLine.isEmpty()) {
            g.text(font, statusLine,
                    panelLeft + 14, 42, statusColor, false);
        }

        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 36);
        g.enableScissor(left - 2, viewportTop, left + contentWidth + 4, viewportBottom);
        if (cards.isEmpty() && !busy) {
            g.centeredText(font, emptyLabel,
                    panelLeft + panelWidth / 2, viewportTop + 20, IntegrationSettingsStyle.SECONDARY);
        } else {
            for (EntryCard c : cards) {
                int drawY = viewportTop + c.y - cardOffset;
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
    public void removed() {
        dragSelection.reset();
        if (textures != null) textures.clear();
    }

    private final class EntryCard {
        static final int HEIGHT = 46, GAP = 5;
        final CollectedSkinHistory.Entry entry;
        final int index, y, width, height = HEIGHT;
        final boolean memberMode;
        final Button selectBtn, keepBtn, membersBtn;
        final CollectPlayers.ModulePortrait portrait;
        final CollectedPlayerStore.SkinMark mark;
        final String normalTitle, keepTitle, metadata;
        final String overflow;
        private List<FormattedCharSequence> tooltip;
        boolean selected, keep;

        EntryCard(int index) {
            this.index = index;
            entry = cardSource.get(index);
            memberMode = inspectingKey != null;
            y = index * (HEIGHT + GAP);
            width = Math.max(1, panelWidth - 36);
            if (memberMode) {
                selectBtn = keepBtn = membersBtn = null;
            } else {
                selectBtn = addWidget(new SettingsButton(0, 0, 22, 18, Component.empty(), () -> toggleSelect(entry)));
                keepBtn = addWidget(new SettingsButton(0, 0, keepWidth, 18, chooseLabel, () -> setKeep(entry)));
                membersBtn = addWidget(new SettingsButton(0, 0, membersWidth, 18, membersLabel, () -> openMembers(entry)));
                updateSelection();
            }
            var skin = entry.skin() == null ? null : new CollectedPlayerStore.Preview(entry.skin(), entry.firstSeen());
            portrait = new CollectPlayers.ModulePortrait(skin, entry.preview());
            mark = player.skinMark(entry.markKey());
            int textWidth = Math.max(1, width - (memberMode ? 54 : 90 + keepWidth + membersWidth));
            String kind = text("history_" + entry.kind(), index + 1, cardSource.size()).getString();
            String number = (index + 1) + " / " + cardSource.size();
            normalTitle = font.width(kind) <= textWidth ? kind : IntegrationSettingsStyle.fit(font, number, textWidth);
            String withKeep = kind + "  ·  " + keepLabel.getString();
            keepTitle = !memberMode && font.width(withKeep) <= textWidth ? withKeep : normalTitle;
            String date = DATE_FMT.format(Instant.ofEpochMilli(entry.firstSeen()));
            String details = date + "  ·  " + text(CollectionSkinTile.markLabel(mark)).getString();
            metadata = font.width(details) <= textWidth ? details : font.width(date) <= textWidth ? date
                    : IntegrationSettingsStyle.fit(font, date.substring(0, date.indexOf(' ')), textWidth);
            overflow = normalTitle.equals(kind) && metadata.equals(details) ? null : kind + "\n" + details;
        }

        void updateSelection() {
            if (memberMode) return;
            boolean checked = selectedKeys.contains(entry.markKey());
            boolean representative = Objects.equals(keepKey, entry.markKey());
            if (checked != selected) selectBtn.setMessage(checked ? Component.literal("✓") : Component.empty());
            if (representative != keep) keepBtn.setMessage(representative ? keepLabel : chooseLabel);
            selected = checked;
            keep = representative;
            selectBtn.active = membersBtn.active = !busy;
            keepBtn.active = !busy && !keep;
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
            boolean hovered = mx >= left && mx < left + width && my >= top && my < top + height;
            int bg = selected ? IntegrationSettingsStyle.FINDER_ROW_SELECTED : hovered ? IntegrationSettingsStyle.FINDER_ROW_HOVER : IntegrationSettingsStyle.FINDER_ROW;
            IntegrationSettingsStyle.roundedRect(g, left, top, width, height, 6, bg);
            if (keep) {
                g.fill(left + 2, top + 6, left + 4, top + height - 6, IntegrationSettingsStyle.ACCENT);
            }
            int avatarX = memberMode ? left + 8 : left + 36;
            int avatarY = top + 9;
            int avatarSize = 28;
            if (!textures.drawLayeredHead(g, portrait, avatarX, avatarY, avatarSize)) {
                fallback.draw(g, font, avatarX + 1, avatarY + 1);
            }
            if (mark != null) {
                CollectionSkinTile.badge(g, avatarX + avatarSize - 7, avatarY + avatarSize - 7, mark);
            }

            int textX = avatarX + avatarSize + 8;
            g.text(font, keep ? keepTitle : normalTitle, textX, top + 9, IntegrationSettingsStyle.TITLE, false);
            g.text(font, metadata, textX, top + 24, selected ? IntegrationSettingsStyle.MUTED : IntegrationSettingsStyle.SECONDARY, false);

            if (overflow != null && hovered && my >= viewportTop && my < viewportBottom
                    && mx >= avatarX && (memberMode || mx < keepBtn.getX()) && !dragSelection.pending()) {
                if (tooltip == null) tooltip = font.split(Component.literal(overflow), Math.min(240, width));
                g.setTooltipForNextFrame(font, tooltip, mx, my);
            }
            if (selectBtn != null && selectBtn.visible) selectBtn.extractRenderState(g, mx, my, delta);
            if (keepBtn != null && keepBtn.visible) keepBtn.extractRenderState(g, mx, my, delta);
            if (membersBtn != null && membersBtn.visible) membersBtn.extractRenderState(g, mx, my, delta);
        }
    }
}

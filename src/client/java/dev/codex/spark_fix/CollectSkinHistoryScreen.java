// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.CommonComponents;
import org.lwjgl.glfw.GLFW;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import static dev.codex.spark_fix.CollectPlayersScreen.text;

final class CollectSkinHistoryScreen extends Screen {
    private static final int HISTORY_CARD = 0xA538526A;
    private static final int HISTORY_SELECTED = 0xD25581A0;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private final Screen parent;
    private final String server;
    private final CollectPlayers collector = CollectPlayers.get();
    private CollectedPlayerStore.Player player;
    private boolean deleted;
    private long lastRevision = Long.MIN_VALUE;
    private CollectedPlayerTextures textures;
    private final CollectedModelLoader models = new CollectedModelLoader(this);
    private List<CollectedSkinHistory.Entry> entries = List.of();
    private Button prev, viewButton, next, stampButton, ignoreButton, mergeButton;
    private int current;
    private int panelLeft, panelWidth, imageSize, imageX, imageTop, footerY, markRowY;
    private int infoX, infoTop, infoWidth, gridX, gridY, tile, columns, first, visible;
    private int stateWidth, kindWidth, dateWidth, stateColor;
    private boolean sideBySide, pending, saveFailed;
    private String state, kind, date;
    private CollectPlayers.ModulePortrait portrait;
    private CollectedSkinHistory.Entry hoveredEntry;
    private List<FormattedCharSequence> hoveredLines;
    private final IntegrationSettingsStyle.EmptyState empty = new IntegrationSettingsStyle.EmptyState();
    private final Component loadingMessage = text("history_loading"), failedMessage = text("history_failed");
    private final Component emptyMessage = text("history_empty"), dragHint = text("detail_drag_rotate");
    private static boolean prefer3dView;
    private boolean needsRefresh = true, loading, failed, rawView = true, rotatingPreview;
    private int request;

    static boolean resolveRawView(boolean hasSkin, boolean prefer3d) {
        return resolveRawView(hasSkin, prefer3d, true);
    }

    static boolean resolveRawView(boolean hasSkin, boolean prefer3d, boolean allowOriginalSkin) {
        return allowOriginalSkin && hasSkin && !prefer3d;
    }

    CollectSkinHistoryScreen(Screen parent, String server, CollectedPlayerStore.Player player) {
        super(text("history_title", player.name().isEmpty() ? player.key() : player.name()));
        this.parent = parent; this.server = server; this.player = player;
    }
    @Override protected void init() {
        if (textures == null) textures = new CollectedPlayerTextures(minecraft);
        panelWidth = Math.max(1, Math.min(500, width - 32));
        panelLeft = (width - panelWidth) / 2;
        footerY = height - 29;
        markRowY = footerY - 26;
        int markGap = 5;
        int markWidth = Math.max(1, Math.min(110, (panelWidth - markGap * 2) / 3));
        int totalMarkW = markWidth * 3 + markGap * 2;
        int markLeft = width / 2 - totalMarkW / 2;
        stampButton = addRenderableWidget(new SettingsButton(markLeft, markRowY, markWidth, 18,
                text("skin_mark_stamp_btn"), () -> toggleSkinMark(CollectedPlayerStore.SkinMark.STAMPED)));
        stampButton.setTooltip(Tooltip.create(text("skin_mark_stamp_hint")));
        ignoreButton = addRenderableWidget(new SettingsButton(markLeft + markWidth + markGap, markRowY, markWidth, 18,
                text("skin_mark_ignore_btn"), () -> toggleSkinMark(CollectedPlayerStore.SkinMark.IGNORED)));
        ignoreButton.setTooltip(Tooltip.create(text("skin_mark_ignore_hint")));
        mergeButton = addRenderableWidget(new SettingsButton(markLeft + (markWidth + markGap) * 2, markRowY, markWidth, 18,
                text("skin_merge_open"), this::openSkinMerge));
        mergeButton.setTooltip(Tooltip.create(text("skin_merge_open_hint")));

        int gap = panelWidth >= 200 ? 4 : 2;
        int buttonWidth = Math.max(1, (panelWidth - gap * 3) / 4);
        boolean compact = buttonWidth < Math.max(font.width(text("history_prev")), font.width(text("history_next"))) + 12;
        prev = addRenderableWidget(new SettingsButton(panelLeft, footerY, buttonWidth, 20,
                compact ? Component.literal("‹") : text("history_prev"), () -> move(-1)));
        prev.setTooltip(Tooltip.create(text("history_prev")));
        viewButton = addRenderableWidget(new SettingsButton(panelLeft + buttonWidth + gap, footerY, buttonWidth, 20,
                text("history_view_3d"), this::toggleView));
        viewButton.setTooltip(Tooltip.create(text("history_view_toggle")));
        next = addRenderableWidget(new SettingsButton(panelLeft + 2 * (buttonWidth + gap), footerY, buttonWidth, 20,
                compact ? Component.literal("›") : text("history_next"), () -> move(1)));
        next.setTooltip(Tooltip.create(text("history_next")));
        int doneX = panelLeft + 3 * (buttonWidth + gap);
        int doneWidth = Math.max(1, panelWidth - 3 * (buttonWidth + gap));
        addRenderableWidget(new SettingsButton(doneX, footerY, doneWidth, 20,
                CommonComponents.GUI_DONE, this::onClose).primary());
        syncPlayerFromCollector();
        if (needsRefresh) reload();
        else update();
    }

    private void reload() {
        needsRefresh = false;
        int generation = ++request;
        loading = true;
        update();
        collector.history(server, player).whenCompleteAsync((list, error) -> {
            if (request != generation) return;
            loading = false; failed = error != null;
            if (error != null) SparkFixClient.LOGGER.warn("Could not open collected skin history for {}", player.key(), error);
            replaceEntries(error == null ? list : List.of());
            update();
            loadModelPreview();
        }, minecraft);
    }

    private void replaceEntries(List<CollectedSkinHistory.Entry> updated) {
        var selected = currentEntry();
        entries = updated;
        current = Math.min(current, Math.max(0, entries.size() - 1));
        if (selected != null && !entries.isEmpty() && !selected.markKey().equals(currentEntry().markKey())) {
            for (int i = 0; i < entries.size(); i++) {
                if (selected.markKey().equals(entries.get(i).markKey())) {
                    current = i;
                    break;
                }
            }
        }
        rawView = resolveRawView(currentSkin() != null, prefer3dView, SparkFixConfig.collectPlayersShowOriginalSkin());
    }
    private void syncPlayerFromCollector() {
        lastRevision = collector.revision();
        var target = collector.target();
        if (target == null || !server.equals(target.key())) return;
        var latest = collector.findView(player.key());
        if (latest != null) {
            player = latest.player();
            deleted = latest.deleted();
        }
    }
    private void move(int delta) {
        int index = Math.clamp(current + delta, 0, Math.max(0, entries.size() - 1));
        if (loading || index == current) return;
        current = index;
        rawView = resolveRawView(currentSkin() != null, prefer3dView, SparkFixConfig.collectPlayersShowOriginalSkin());
        update();
        loadModelPreview();
    }
    private java.nio.file.Path currentSkin() { return entries.isEmpty() ? null : entries.get(current).skin(); }
    private CollectedSkinHistory.Entry currentEntry() { return entries.isEmpty() ? null : entries.get(current); }
    private void toggleView() {
        if (currentSkin() == null || !SparkFixConfig.collectPlayersShowOriginalSkin()) return;
        prefer3dView = !prefer3dView;
        rawView = resolveRawView(true, prefer3dView, true);
        update();
        loadModelPreview();
    }
    private void toggleSkinMark(CollectedPlayerStore.SkinMark targetMark) {
        var entry = currentEntry();
        if (entry == null || deleted || collector.stampPending(server, player.key())) return;
        var existing = player.skinMark(entry.markKey());
        var next = existing == targetMark ? null : targetMark;
        collector.setSkinMark(minecraft, server, player, entry.markKey(), next);
        update();
    }
    private void openSkinMerge() {
        if (loading || deleted || entries.isEmpty()) return;
        minecraft.setScreenAndShow(new CollectSkinMergeScreen(this, server, player, entries, this::replaceEntries));
    }

    private void update() {
        boolean allowOriginal = SparkFixConfig.collectPlayersShowOriginalSkin();
        prev.active = !loading && current > 0;
        next.active = !loading && current + 1 < entries.size();
        viewButton.active = !loading && allowOriginal && currentSkin() != null;
        String previewLabel = minecraft.level == null ? "history_view_head" : "history_view_3d";
        viewButton.setMessage(text(rawView ? previewLabel : "history_view_original"));
        viewButton.setTooltip(Tooltip.create(text(allowOriginal ? "history_view_toggle" : "history_view_original_disabled")));
        var entry = currentEntry();
        boolean hasEntry = !loading && !failed && entry != null;
        pending = collector.stampPending(server, player.key());
        saveFailed = collector.stampFailed(player.key());
        boolean canMark = hasEntry && !deleted && !pending;
        var mark = entry == null ? null : player.skinMark(entry.markKey());
        stampButton.visible = ignoreButton.visible = mergeButton.visible = hasEntry;
        stampButton.active = ignoreButton.active = mergeButton.active = canMark;
        stampButton.setMessage(text(mark == CollectedPlayerStore.SkinMark.STAMPED ? "skin_mark_stamped_btn" : "skin_mark_stamp_btn"));
        ignoreButton.setMessage(text(mark == CollectedPlayerStore.SkinMark.IGNORED ? "skin_mark_ignored_btn" : "skin_mark_ignore_btn"));
        if (hasEntry) updateInfo(entry, mark);
        else visible = 0;
    }
    @Override public void tick() {
        collector.refreshViews(minecraft);
        if (lastRevision != collector.revision() || pending != collector.stampPending(server, player.key())
                || saveFailed != collector.stampFailed(player.key())) {
            syncPlayerFromCollector();
            update();
        }
        if (models.model() != null) models.model().tick();
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (event.button() != GLFW.GLFW_MOUSE_BUTTON_LEFT) return super.mouseClicked(event, doubleClick);
        int target = tileAt(event.x(), event.y());
        if (target >= 0) {
            move(target - current);
            return true;
        }
        if (!rawView && models.model() != null) {
            int x = imageX, y = imageTop;
            if (event.x() >= x && event.x() < x + imageSize && event.y() >= y && event.y() < y + imageSize) {
                rotatingPreview = true;
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }
    @Override public boolean mouseScrolled(double mx, double my, double horizontal, double vertical) {
        if (!loading && entries.size() > 1 && vertical != 0 && mx >= panelLeft && mx < panelLeft + panelWidth
                && my >= 36 && my < markRowY) {
            move(vertical > 0 ? -1 : 1);
            return true;
        }
        return super.mouseScrolled(mx, my, horizontal, vertical);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (rotatingPreview && models.model() != null) {
            models.model().rotate((int) Math.round(deltaX * 2));
            return true;
        }
        return super.mouseDragged(event, deltaX, deltaY);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (rotatingPreview) {
            rotatingPreview = false;
            return true;
        }
        return super.mouseReleased(event);
    }
    @Override public boolean keyPressed(KeyEvent event) {
        if (event.key() == GLFW.GLFW_KEY_LEFT && prev.active) { move(-1); return true; }
        if (event.key() == GLFW.GLFW_KEY_RIGHT && next.active) { move(1); return true; }
        return super.keyPressed(event);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor g, int mx, int my, float delta) {
        super.extractRenderState(g, mx, my, delta);
        if (loading || failed || entries.isEmpty()) {
            empty.draw(g, font, IntegrationSettingsStyle.Glyph.HISTORY,
                    loading ? loadingMessage : failed ? failedMessage : emptyMessage, width / 2, 36, footerY - 8,
                    panelWidth - 20, failed ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.SECONDARY);
            return;
        }
        var e = entries.get(current);
        int x = imageX, y = imageTop;
        drawInfo(g, mx, my);
        IntegrationSettingsStyle.roundedRect(g, x - 8, y - 8, imageSize + 16, imageSize + 16, 8, HISTORY_CARD);
        boolean drew3dModel = false;
        if (rawView && e.skin() != null) {
            var raw = portrait.skin();
            if (!textures.drawSkin(g, raw, x, y, imageSize, imageSize)) {
                String status = textures.skinFailed(raw) ? "history_skin_missing" : "history_skin_loading";
                g.centeredText(font, IntegrationSettingsStyle.fit(font, text(status).getString(), imageSize), x + imageSize / 2, y + imageSize / 2,
                        IntegrationSettingsStyle.SECONDARY);
            }
        } else if (models.model() != null && e.skin() != null && models.model().draw(g, x, y, imageSize, mx, my, delta)) {
            drew3dModel = true;
            if (!rotatingPreview && mx >= x && mx < x + imageSize && my >= y && my < y + imageSize) {
                g.setTooltipForNextFrame(font, dragHint, mx, my);
            }
        } else {
            textures.drawLayeredHead(g, portrait, x, y, imageSize);
        }
        var mark = player.skinMark(e.markKey());
        if (mark != null) {
            if (drew3dModel) g.nextStratum();
            CollectionSkinTile.badge(g, x + imageSize - 3, y + imageSize - 3, mark);
        }
    }

    private void layoutPreview() {
        boolean wide = panelWidth >= 400 && height >= 278;
        int bodyTop = 39;
        int bodyHeight = markRowY - bodyTop - 7;
        if (wide) {
            imageSize = Math.min(184, Math.min(panelWidth * 2 / 5, bodyHeight - 16));
            imageX = panelLeft + 19;
            imageTop = bodyTop + (bodyHeight - imageSize) / 2;
            infoX = imageX + imageSize + 28;
            infoWidth = panelLeft + panelWidth - 12 - infoX;
            columns = Math.min(5, (infoWidth + 6) / 45);
            if (entries.size() > columns && entries.size() <= 2 * columns) columns = (entries.size() + 1) / 2;
            tile = Math.min(50, Math.min((infoWidth + 6) / columns - 6, (bodyHeight - 66) / 2));
        } else {
            infoX = panelLeft + 5;
            infoWidth = panelWidth - 10;
            tile = height >= 300 && entries.size() > 1 ? 30 : 0;
            columns = tile == 0 ? 0 : Math.max(1, (infoWidth + 6) / (tile + 6));
            imageSize = Math.min(148, Math.min(panelWidth - 32, bodyHeight - 45 - (tile == 0 ? 0 : tile + 10)));
            imageX = (width - imageSize) / 2;
            imageTop = bodyTop + 8 + Math.max(0, (bodyHeight - imageSize - 45 - (tile == 0 ? 0 : tile + 10)) / 2);
        }
        int capacity = columns * (wide ? 2 : 1);
        visible = Math.min(capacity, entries.size());
        first = capacity == 0 ? 0 : Math.min(current / capacity * capacity, entries.size() - visible);
        int gridHeight = visible == 0 ? 0 : visible > columns ? 2 * tile + 6 : tile;
        infoTop = wide ? bodyTop + (bodyHeight - gridHeight - 49) / 2 : imageTop + imageSize + 14;
        gridX = infoX + (infoWidth - (Math.min(columns, visible) * (tile + 6) - 6)) / 2;
        gridY = infoTop + (wide ? 49 : 35);
        sideBySide = wide;
        hoveredEntry = null;
    }

    private int tileAt(double x, double y) {
        if (visible == 0 || x < gridX || y < gridY) return -1;
        int step = tile + 6;
        int dx = (int)(x - gridX), dy = (int)(y - gridY);
        int column = dx / step, slot = dy / step * columns + column;
        if (column >= columns || slot >= visible || dx % step >= tile || dy % step >= tile) return -1;
        return first + slot;
    }

    private void updateInfo(CollectedSkinHistory.Entry entry, CollectedPlayerStore.SkinMark mark) {
        layoutPreview();
        portrait = new CollectPlayers.ModulePortrait(entry.original(), entry.preview());
        kind = text("history_" + entry.kind(), current + 1, entries.size()).getString();
        state = text(CollectionSkinTile.markLabel(mark)).getString();
        stateColor = mark == null ? IntegrationSettingsStyle.SECONDARY : mark == CollectedPlayerStore.SkinMark.STAMPED
                ? IntegrationSettingsStyle.SUCCESS : IntegrationSettingsStyle.WARNING;
        if (pending) {
            state = text("stamp_saving").getString();
        } else if (saveFailed) {
            state = text("detail_save_failed").getString();
            stateColor = IntegrationSettingsStyle.CONTROL_ERROR;
        }
        state = IntegrationSettingsStyle.fit(font, state, infoWidth / 2 - 10);
        stateWidth = font.width(state) + 12;
        kind = IntegrationSettingsStyle.fit(font, kind, infoWidth - stateWidth - 8);
        kindWidth = font.width(kind);
        date = IntegrationSettingsStyle.fit(font, text("history_date", DATE.format(Instant.ofEpochMilli(entry.firstSeen()))).getString(), infoWidth);
        dateWidth = font.width(date);
    }

    private void drawInfo(GuiGraphicsExtractor g, int mx, int my) {
        int x = sideBySide ? infoX : (width - kindWidth - stateWidth - 8) / 2;
        g.text(font, kind, x, infoTop, IntegrationSettingsStyle.TITLE, false);
        int badgeX = sideBySide ? infoX + infoWidth - stateWidth : x + kindWidth + 8;
        IntegrationSettingsStyle.roundedRect(g, badgeX, infoTop - 3, stateWidth, 14, 6, HISTORY_SELECTED);
        g.text(font, state, badgeX + 6, infoTop, stateColor, false);
        g.text(font, date, sideBySide ? infoX : (width - dateWidth) / 2, infoTop + (sideBySide ? 17 : 13),
                IntegrationSettingsStyle.SECONDARY, false);
        if (visible == 0) return;
        if (sideBySide) g.fill(infoX, gridY - 12, infoX + infoWidth, gridY - 11, IntegrationSettingsStyle.DIVIDER);
        int hovered = tileAt(mx, my);
        for (int i = 0; i < visible; i++) {
            int index = first + i;
            var entry = entries.get(index);
            var mark = player.skinMark(entry.markKey());
            int left = gridX + i % columns * (tile + 6);
            int top = gridY + i / columns * (tile + 6);
            CollectionSkinTile.draw(g, textures, entry, mark, left, top, tile, index == current, hovered == index);
            if (hovered == index) {
                if (hoveredEntry != entry) {
                    hoveredEntry = entry;
                    var tip = text("history_" + entry.kind(), index + 1, entries.size()).copy()
                            .append("\n").append(text("history_date", DATE.format(Instant.ofEpochMilli(entry.firstSeen()))))
                            .append("\n").append(text("skin_mark_status_line", text(CollectionSkinTile.markLabel(mark))));
                    hoveredLines = font.split(tip, Math.min(240, panelWidth - 10));
                }
                g.setTooltipForNextFrame(font, hoveredLines, mx, my);
            }
        }
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        IntegrationSettingsStyle.sheet(graphics, panelLeft - 8, 4, panelWidth + 16, height - 8);
        IntegrationSettingsStyle.heading(graphics, font, title, panelLeft + 14, 12, panelWidth - 28, IntegrationSettingsStyle.Glyph.HISTORY);
        graphics.fill(panelLeft + 14, 32, panelLeft + panelWidth - 14, 33, IntegrationSettingsStyle.DIVIDER);
        graphics.fill(panelLeft + 14, footerY - 5, panelLeft + panelWidth - 14, footerY - 4, IntegrationSettingsStyle.DIVIDER);
    }

    private void loadModelPreview() {
        rotatingPreview = false;
        if (rawView) models.clear();
        else models.history(player, currentEntry());
    }

    @Override public void removed() {
        needsRefresh = true;
        request++;
        models.clear();
        if (textures != null) textures.clear();
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }
}

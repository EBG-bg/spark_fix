package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.CommonComponents;
import org.lwjgl.glfw.GLFW;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import static dev.codex.spark_fix.CollectPlayersScreen.text;

final class CollectSkinHistoryScreen extends Screen {
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    private final Screen parent;
    private final String server;
    private final CollectPlayers collector = CollectPlayers.get();
    private CollectedPlayerStore.Player player;
    private boolean deleted;
    private long lastRevision = Long.MIN_VALUE;
    private CollectedPlayerTextures textures;
    private CollectedPlayerModelPreview modelPreview;
    private List<CollectedSkinHistory.Entry> entries = List.of();
    private Button prev, viewButton, next, stampButton, ignoreButton, mergeButton;
    private int current;
    private int panelLeft, panelWidth, imageSize, imageTop, footerY, markRowY;
    private static boolean prefer3dView;
    private boolean loading, failed, rawView = true, rotatingPreview;
    private int request;
    private int modelRequest;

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
        imageSize = Math.max(1, Math.min(148, Math.min(panelWidth - 32, height - 160)));
        imageTop = Math.max(38, (markRowY - 38 - imageSize - 28) / 2 + 38);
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
                CommonComponents.GUI_DONE, this::onClose));
        syncPlayerFromCollector();
        int generation = ++request;
        loading = true;
        update();
        collector.history(server, player).whenComplete((list, error) -> minecraft.execute(() -> {
            if (request != generation) return;
            loading = false; failed = error != null;
            if (error != null) SparkFixClient.LOGGER.warn("Could not open collected skin history for {}", player.key(), error);
            entries = list == null ? List.of() : list;
            current = Math.min(current, Math.max(0, entries.size() - 1));
            rawView = resolveRawView(currentSkin() != null, prefer3dView, SparkFixConfig.collectPlayersShowOriginalSkin());
            update();
            loadModelPreview();
        }));
    }
    private void syncPlayerFromCollector() {
        lastRevision = collector.revision();
        var target = collector.target();
        if (target == null || !server.equals(target.key())) return;
        var latest = collector.views().stream()
                .filter(row -> player.key().equals(row.player().key())).findFirst().orElse(null);
        if (latest != null) {
            player = latest.player();
            deleted = latest.deleted();
        }
    }
    private void move(int delta) {
        current = Math.clamp(current + delta, 0, Math.max(0, entries.size() - 1));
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
        minecraft.setScreenAndShow(new CollectSkinMergeScreen(this, server, player, entries, updated -> {
            entries = updated == null ? List.of() : updated;
            current = Math.min(current, Math.max(0, entries.size() - 1));
            rawView = resolveRawView(currentSkin() != null, prefer3dView, SparkFixConfig.collectPlayersShowOriginalSkin());
        }));
    }

    private void update() {
        boolean allowOriginal = SparkFixConfig.collectPlayersShowOriginalSkin();
        prev.active = !loading && current > 0;
        next.active = !loading && current + 1 < entries.size();
        viewButton.active = !loading && allowOriginal && currentSkin() != null;
        viewButton.setMessage(text(rawView ? "history_view_3d" : "history_view_original"));
        viewButton.setTooltip(Tooltip.create(text(allowOriginal ? "history_view_toggle" : "history_view_original_disabled")));
        var entry = currentEntry();
        boolean hasEntry = !loading && !failed && entry != null;
        boolean canMark = hasEntry && !deleted && !collector.stampPending(server, player.key());
        var mark = entry == null ? null : player.skinMark(entry.markKey());
        stampButton.visible = ignoreButton.visible = mergeButton.visible = hasEntry;
        stampButton.active = ignoreButton.active = mergeButton.active = canMark;
        stampButton.setMessage(text(mark == CollectedPlayerStore.SkinMark.STAMPED ? "skin_mark_stamped_btn" : "skin_mark_stamp_btn"));
        ignoreButton.setMessage(text(mark == CollectedPlayerStore.SkinMark.IGNORED ? "skin_mark_ignored_btn" : "skin_mark_ignore_btn"));
    }
    @Override public void tick() {
        collector.refreshViews(minecraft);
        if (lastRevision != collector.revision()) {
            syncPlayerFromCollector();
            update();
        }
        if (modelPreview != null) modelPreview.tick();
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (!rawView && modelPreview != null && event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            int x = (width - imageSize) / 2, y = imageTop;
            if (event.x() >= x && event.x() < x + imageSize && event.y() >= y && event.y() < y + imageSize) {
                rotatingPreview = true;
                return true;
            }
        }
        return super.mouseClicked(event, doubleClick);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double deltaX, double deltaY) {
        if (rotatingPreview && modelPreview != null) {
            modelPreview.rotate((int) Math.round(deltaX * 2));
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
            g.centeredText(font, IntegrationSettingsStyle.fit(font,
                    text(loading ? "history_loading" : failed ? "history_failed" : "history_empty").getString(), panelWidth - 24),
                    width / 2, height / 2, failed ? IntegrationSettingsStyle.WARNING : IntegrationSettingsStyle.SECONDARY);
            return;
        }
        var e = entries.get(current);
        int x = (width - imageSize) / 2, y = imageTop;
        IntegrationSettingsStyle.roundedRect(g, x - 8, y - 8, imageSize + 16, imageSize + 16, 8,
                IntegrationSettingsStyle.MODULE_CARD);
        boolean drew3dModel = false;
        if (rawView && e.skin() != null) {
            var raw = new CollectedPlayerStore.Preview(e.skin(), e.firstSeen());
            if (!textures.drawSkin(g, raw, x, y, imageSize, imageSize)) {
                String status = textures.skinFailed(raw) ? "history_skin_missing" : "history_skin_loading";
                g.centeredText(font, text(status), width / 2, y + imageSize / 2,
                        IntegrationSettingsStyle.SECONDARY);
            }
        } else if (modelPreview != null && e.skin() != null && modelPreview.draw(g, x, y, imageSize, mx, my, delta)) {
            drew3dModel = true;
            if (!rotatingPreview && mx >= x && mx < x + imageSize && my >= y && my < y + imageSize) {
                g.setTooltipForNextFrame(font, text("detail_drag_rotate"), mx, my);
            }
        } else {
            var skinPreview = e.skin() == null ? null : new CollectedPlayerStore.Preview(e.skin(), e.firstSeen());
            if (!textures.drawLayeredHead(g, new CollectPlayers.ModulePortrait(skinPreview, e.preview()), x, y, imageSize)) {
                var picture = textures.get(e.preview(), e.size());
                if (picture != null && picture.id != null) {
                    g.blit(RenderPipelines.GUI_TEXTURED, picture.id, x, y, 0, 0, imageSize, imageSize,
                            e.size(), e.size(), e.size(), e.size());
                }
            }
        }
        var mark = player.skinMark(e.markKey());
        if (mark != null) {
            if (drew3dModel) g.nextStratum();
            CollectPlayerDetailsScreen.drawSkinMarkBadge(g, x + imageSize - 3, y + imageSize - 3, mark);
        }
        int labelY = y + imageSize + 8;
        String kind = IntegrationSettingsStyle.fit(font,
                text("history_" + e.kind(), current + 1, entries.size()).getString(), panelWidth - 24);
        String markKey = mark == CollectedPlayerStore.SkinMark.STAMPED ? "skin_mark_stamped"
                : mark == CollectedPlayerStore.SkinMark.IGNORED ? "skin_mark_ignored" : "skin_mark_none";
        Component statusLine;
        int statusColor = IntegrationSettingsStyle.SECONDARY;
        if (collector.stampPending(server, player.key())) {
            statusLine = text("stamp_saving");
        } else if (collector.stampFailed(player.key())) {
            statusLine = text("detail_save_failed");
            statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
        } else {
            statusLine = Component.literal(text("history_date", DATE.format(Instant.ofEpochMilli(e.firstSeen()))).getString()
                    + "  ·  " + text("skin_mark_status_line", text(markKey)).getString());
        }
        g.centeredText(font, kind, width / 2, labelY, IntegrationSettingsStyle.TITLE);
        g.centeredText(font, IntegrationSettingsStyle.fit(font, statusLine.getString(), panelWidth - 24),
                width / 2, labelY + font.lineHeight + 3, statusColor);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        IntegrationSettingsStyle.collectionSheet(graphics, panelLeft - 8, 4, panelWidth + 16, height - 8);
        IntegrationSettingsStyle.title(graphics, font, title, panelLeft + 14, 12, panelWidth - 28);
        graphics.fill(panelLeft + 14, 32, panelLeft + panelWidth - 14, 33, IntegrationSettingsStyle.DIVIDER);
        graphics.fill(panelLeft + 14, footerY - 5, panelLeft + panelWidth - 14, footerY - 4, IntegrationSettingsStyle.DIVIDER);
    }

    private void loadModelPreview() {
        int generation = ++modelRequest;
        closeModelPreview();
        if (rawView || minecraft.level == null || entries.isEmpty()) return;
        var skin = entries.get(current).skin();
        if (skin == null) return;
        java.util.concurrent.CompletableFuture.supplyAsync(() -> {
            try (var input = java.nio.file.Files.newInputStream(skin)) {
                return CollectedPlayerImages.checkedSkin(input.readNBytes(CollectedPlayerImages.MAX_SKIN_PNG_BYTES + 1));
            } catch (java.io.IOException failure) {
                throw new java.util.concurrent.CompletionException(failure);
            }
        }, net.minecraft.util.Util.nonCriticalIoPool()).whenComplete((bytes, failure) -> minecraft.execute(() -> {
            if (generation != modelRequest || minecraft.gui.screen() != this) return;
            if (failure != null) {
                SparkFixClient.LOGGER.debug("Could not load an archived skin for the 3D preview", failure);
                return;
            }
            modelPreview = CollectedPlayerModelPreview.create(minecraft, player, bytes, entries.get(current).model());
        }));
    }

    private void closeModelPreview() {
        if (modelPreview != null) {
            modelPreview.close();
            modelPreview = null;
        }
    }

    @Override public void removed() {
        request++;
        modelRequest++;
        closeModelPreview();
        if (textures != null) textures.clear();
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public void onClose() { minecraft.setScreenAndShow(parent); }
}

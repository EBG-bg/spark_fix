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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** Wishlist subscription manager and live-TAB reminder inbox for Collect Players. */
final class CollectWishlistScreen extends Screen {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final long[] COOLDOWN_PRESETS = {
            5L * 60_000L,
            15L * 60_000L,
            60L * 60_000L,
            6L * 60L * 60_000L,
            24L * 60L * 60_000L
    };
    private static final long DEFAULT_COOLDOWN = COOLDOWN_PRESETS[0];
    private static final long MUTE_DURATION_MS = 60L * 60_000L;

    private enum Tab { NOTICES, RULES }

    private final Screen parent;
    private final String serverKey;
    private final CollectedPlayerStore.Player focusPlayer;
    private final String focusSkinKey;
    private final CollectPlayers collector = CollectPlayers.get();
    private CollectedPlayerTextures textures;
    private Tab tab;
    private CollectionWishlist.Snapshot snapshot = new CollectionWishlist.Snapshot(List.of(), List.of());
    private Map<String, CollectedPlayerStore.View> viewsByKey = Map.of();
    private final List<NoticeCard> noticeCards = new ArrayList<>();
    private final List<RuleCard> ruleCards = new ArrayList<>();
    private Button noticesTabBtn, rulesTabBtn, subPlayerBtn, subNewSkinBtn, subSkinBtn, refreshBtn;
    private Component status = Component.empty();
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private boolean loading;
    private boolean mutating;
    private int loadRequest;
    private long lastWishlistRevision = Long.MIN_VALUE;
    private long lastViewRevision = Long.MIN_VALUE;
    private long nextMuteExpiry = Long.MAX_VALUE;
    private int muteCheckTicks;
    private int panelLeft, panelWidth, viewportTop, viewportBottom, maxScroll;
    private double scroll, targetScroll;
    private int lastSyncedOffset = Integer.MIN_VALUE;
    private long lastFrame;
    private boolean draggingScroll;

    CollectWishlistScreen(Screen parent, String serverKey, CollectedPlayerStore.Player focusPlayer, String focusSkinKey) {
        super(text("wishlist_title"));
        this.parent = parent;
        this.serverKey = serverKey;
        this.focusPlayer = focusPlayer;
        this.focusSkinKey = focusSkinKey;
        this.tab = focusPlayer != null ? Tab.RULES : Tab.NOTICES;
    }

    @Override
    protected void init() {
        clearWidgets();
        noticeCards.clear();
        ruleCards.clear();
        draggingScroll = false;
        lastSyncedOffset = Integer.MIN_VALUE;
        if (textures == null) textures = new CollectedPlayerTextures(minecraft);
        panelWidth = Math.min(620, Math.max(240, width - 24));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);

        int tabW = Math.max(1, (contentWidth - 6) / 2);
        noticesTabBtn = addRenderableWidget(new SettingsButton(left, 38, tabW, 20,
                noticesTabLabel(), () -> switchTab(Tab.NOTICES)));
        rulesTabBtn = addRenderableWidget(new SettingsButton(left + tabW + 6, 38, contentWidth - tabW - 6, 20,
                rulesTabLabel(), () -> switchTab(Tab.RULES)));

        int nextY = 63;
        if (focusPlayer != null) {
            int subGap = 4;
            boolean hasSkin = focusSkinKey != null && !focusSkinKey.isBlank();
            if (hasSkin) {
                int subW = Math.max(1, (contentWidth - subGap * 2) / 3);
                int lastW = Math.max(1, contentWidth - (subW + subGap) * 2);
                subPlayerBtn = addRenderableWidget(new SettingsButton(left, nextY, subW, 18,
                        text("wishlist_sub_player"), () -> quickSubscribe(null, true)));
                subNewSkinBtn = addRenderableWidget(new SettingsButton(left + subW + subGap, nextY, subW, 18,
                        text("wishlist_sub_new_only"), this::quickSubscribeNewSkins));
                subSkinBtn = addRenderableWidget(new SettingsButton(left + (subW + subGap) * 2, nextY, lastW, 18,
                        text("wishlist_sub_skin"), () -> quickSubscribe(focusSkinKey, false)));
                subSkinBtn.setTooltip(Tooltip.create(text("wishlist_sub_skin_hint")));
            } else {
                int subW = Math.max(1, (contentWidth - subGap) / 2);
                subPlayerBtn = addRenderableWidget(new SettingsButton(left, nextY, subW, 18,
                        text("wishlist_sub_player"), () -> quickSubscribe(null, true)));
                subNewSkinBtn = addRenderableWidget(new SettingsButton(left + subW + subGap, nextY,
                        Math.max(1, contentWidth - subW - subGap), 18,
                        text("wishlist_sub_new_only"), this::quickSubscribeNewSkins));
                subSkinBtn = null;
            }
            subPlayerBtn.setTooltip(Tooltip.create(text("wishlist_sub_player_hint")));
            subNewSkinBtn.setTooltip(Tooltip.create(text("wishlist_sub_new_only_hint")));
            nextY += 24;
        } else {
            subPlayerBtn = null;
            subNewSkinBtn = null;
            subSkinBtn = null;
        }

        viewportTop = nextY + 16;
        viewportBottom = Math.max(viewportTop + 24, height - 42);
        int footerY = height - 30;
        int btnW = Math.max(1, Math.min(118, (contentWidth - 6) / 2));
        refreshBtn = addRenderableWidget(new SettingsButton(left, footerY, btnW, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::loadWishlist));
        addRenderableWidget(new SettingsButton(left + contentWidth - btnW, footerY, btnW, 20,
                CommonComponents.GUI_BACK, this::onClose));

        indexViews();
        loadWishlist();
    }

    @Override
    protected void repositionElements() {
        rebuildWidgets();
    }

    @Override
    public void tick() {
        super.tick();
        collector.refreshViews(minecraft);
        if (lastViewRevision != collector.revision()) {
            lastViewRevision = collector.revision();
            indexViews();
            rebuildCards();
        }
        if (loading || mutating) return;
        long currentRev = collector.wishlistRevision();
        if (lastWishlistRevision != currentRev) {
            loadWishlist();
            return;
        }
        if (nextMuteExpiry != Long.MAX_VALUE && ++muteCheckTicks >= 60) {
            muteCheckTicks = 0;
            if (System.currentTimeMillis() >= nextMuteExpiry) {
                loadWishlist();
            }
        }
    }

    private Component noticesTabLabel() {
        return text("wishlist_tab_notices", snapshot.notices().size());
    }

    private Component rulesTabLabel() {
        return text("wishlist_tab_rules", snapshot.rules().size());
    }

    private void switchTab(Tab target) {
        if (tab == target) return;
        tab = target;
        targetScroll = scroll = 0;
        rebuildCards();
        updateButtons();
    }

    private void indexViews() {
        lastViewRevision = collector.revision();
        var map = new HashMap<String, CollectedPlayerStore.View>();
        for (var view : collector.views()) {
            map.put(view.player().key(), view);
            if (view.headOwner() != null) map.put(view.headOwner().key(), view);
        }
        viewsByKey = map;
    }

    private void loadWishlist() {
        if (loading) return;
        indexViews();
        lastWishlistRevision = collector.wishlistRevision();
        muteCheckTicks = 0;
        int generation = ++loadRequest;
        loading = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.wishlist(serverKey).whenComplete((snap, error) -> minecraft.execute(() -> {
            if (generation != loadRequest || minecraft.gui.screen() != this) return;
            loading = false;
            lastWishlistRevision = collector.wishlistRevision();
            if (error != null) {
                snapshot = new CollectionWishlist.Snapshot(List.of(), List.of());
                nextMuteExpiry = Long.MAX_VALUE;
                status = text("wishlist_load_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                snapshot = snap == null ? new CollectionWishlist.Snapshot(List.of(), List.of()) : snap;
                computeNextMuteExpiry();
                if (focusPlayer == null && snapshot.notices().isEmpty() && !snapshot.rules().isEmpty() && tab == Tab.NOTICES) {
                    tab = Tab.RULES;
                }
                status = text("wishlist_scope_hint");
                statusColor = IntegrationSettingsStyle.SECONDARY;
            }
            rebuildCards();
            updateButtons();
        }));
    }

    private void computeNextMuteExpiry() {
        long now = System.currentTimeMillis();
        long earliest = Long.MAX_VALUE;
        for (var rule : snapshot.rules()) {
            long until = rule.mutedUntil();
            if (until > now && until < earliest) earliest = until;
        }
        nextMuteExpiry = earliest;
    }

    private void quickSubscribe(String skinKey, boolean newSkins) {
        if (mutating || focusPlayer == null) return;
        mutating = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.setWish(serverKey, focusPlayer, skinKey, newSkins, true, 0L, DEFAULT_COOLDOWN)
                .whenComplete((rule, error) -> minecraft.execute(() -> {
                    if (minecraft.gui.screen() != this) return;
                    mutating = false;
                    if (error != null) {
                        status = text("wishlist_save_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                        statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                        updateButtons();
                    } else {
                        tab = Tab.RULES;
                        status = text("wishlist_saved");
                        statusColor = IntegrationSettingsStyle.SUCCESS;
                        loadWishlist();
                    }
                }));
    }

    private void quickSubscribeNewSkins() {
        if (mutating || focusPlayer == null) return;
        mutating = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.setNewSkinWish(serverKey, focusPlayer, true, 0L, DEFAULT_COOLDOWN)
                .whenComplete((rule, error) -> minecraft.execute(() -> {
                    if (minecraft.gui.screen() != this) return;
                    mutating = false;
                    if (error != null) {
                        status = text("wishlist_save_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                        statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                        updateButtons();
                    } else {
                        tab = Tab.RULES;
                        status = text("wishlist_saved");
                        statusColor = IntegrationSettingsStyle.SUCCESS;
                        loadWishlist();
                    }
                }));
    }

    private void updateRule(CollectionWishlist.Rule rule, boolean newSkins, boolean enabled,
                            long mutedUntil, long cooldownMillis) {
        if (mutating || rule == null) return;
        mutating = true;
        updateButtons();
        collector.updateWish(serverKey, rule.id(), rule.newSkinsOnly() || newSkins, enabled, mutedUntil, cooldownMillis)
                .whenComplete((saved, error) -> minecraft.execute(() -> {
                    if (minecraft.gui.screen() != this) return;
                    mutating = false;
                    if (error != null) {
                        String code = BackendOperations.errorCode(error);
                        status = text("wishlist_save_failed", BackendOperationText.errorText(code));
                        statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                        if ("WISHLIST_RULE_STALE".equalsIgnoreCase(code) || "PLAYER_STALE".equalsIgnoreCase(code)) {
                            loadWishlist();
                        } else {
                            updateButtons();
                        }
                    } else {
                        status = text("wishlist_saved");
                        statusColor = IntegrationSettingsStyle.SUCCESS;
                        loadWishlist();
                    }
                }));
    }

    private void removeRule(CollectionWishlist.Rule rule) {
        if (mutating) return;
        mutating = true;
        updateButtons();
        collector.removeWish(serverKey, rule.id()).whenComplete((ignored, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            mutating = false;
            if (error != null) {
                status = text("wishlist_save_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                updateButtons();
            } else {
                status = text("wishlist_removed");
                statusColor = IntegrationSettingsStyle.SECONDARY;
                loadWishlist();
            }
        }));
    }

    private void acknowledgeNotice(CollectionWishlist.Notice notice) {
        if (mutating) return;
        mutating = true;
        updateButtons();
        collector.acknowledgeWish(serverKey, notice.id()).whenComplete((ignored, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            mutating = false;
            if (error != null) {
                status = text("wishlist_ack_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                updateButtons();
            } else {
                status = text("wishlist_acked");
                statusColor = IntegrationSettingsStyle.SUCCESS;
                loadWishlist();
            }
        }));
    }

    private static long nextCooldown(long current) {
        for (int i = 0; i < COOLDOWN_PRESETS.length; i++) {
            if (current <= COOLDOWN_PRESETS[i]) {
                return COOLDOWN_PRESETS[(i + 1) % COOLDOWN_PRESETS.length];
            }
        }
        return COOLDOWN_PRESETS[0];
    }

    private static Component formatCooldown(long millis) {
        long minutes = Math.max(1L, millis / 60_000L);
        if (minutes < 60) return text("wishlist_cd_min", minutes);
        return text("wishlist_cd_hour", minutes / 60);
    }

    private boolean hasPlayerRule(String playerKey) {
        for (var r : snapshot.rules()) {
            if (r.playerKey().equals(playerKey) && !r.newSkinsOnly() && r.skinKey() == null) return true;
        }
        return false;
    }

    private boolean hasNewSkinsOnlyRule(String playerKey) {
        for (var r : snapshot.rules()) {
            if (r.playerKey().equals(playerKey) && r.newSkinsOnly()) return true;
        }
        return false;
    }

    private boolean hasSkinRule(String playerKey, String skinKey) {
        for (var r : snapshot.rules()) {
            if (r.playerKey().equals(playerKey) && !r.newSkinsOnly() && Objects.equals(r.skinKey(), skinKey)) return true;
        }
        return false;
    }

    private Component fitButton(Button button, Component label) {
        return font.width(label) > button.getWidth() - 8
                ? Component.literal(IntegrationSettingsStyle.fit(font, label.getString(), button.getWidth() - 8)) : label;
    }

    private void updateButtons() {
        if (noticesTabBtn != null) {
            noticesTabBtn.setMessage(noticesTabLabel());
            noticesTabBtn.active = tab != Tab.NOTICES;
        }
        if (rulesTabBtn != null) {
            rulesTabBtn.setMessage(rulesTabLabel());
            rulesTabBtn.active = tab != Tab.RULES;
        }
        if (refreshBtn != null) refreshBtn.active = !loading && !mutating;
        if (subPlayerBtn != null && focusPlayer != null) {
            subPlayerBtn.active = !mutating;
            subPlayerBtn.setMessage(fitButton(subPlayerBtn, text(hasPlayerRule(focusPlayer.key())
                    ? "wishlist_sub_player_active" : "wishlist_sub_player")));
        }
        if (subNewSkinBtn != null && focusPlayer != null) {
            subNewSkinBtn.active = !mutating;
            subNewSkinBtn.setMessage(fitButton(subNewSkinBtn, text(hasNewSkinsOnlyRule(focusPlayer.key())
                    ? "wishlist_sub_new_only_active" : "wishlist_sub_new_only")));
        }
        if (subSkinBtn != null && focusPlayer != null && focusSkinKey != null) {
            subSkinBtn.active = !mutating;
            subSkinBtn.setMessage(fitButton(subSkinBtn, text(hasSkinRule(focusPlayer.key(), focusSkinKey)
                    ? "wishlist_sub_skin_active" : "wishlist_sub_skin")));
        }
    }

    private void rebuildCards() {
        for (NoticeCard c : noticeCards) c.detach();
        for (RuleCard c : ruleCards) c.detach();
        noticeCards.clear();
        ruleCards.clear();
        int contentWidth = Math.max(1, panelWidth - 36);
        int y = 0;
        if (tab == Tab.NOTICES) {
            for (var notice : snapshot.notices()) {
                var view = viewsByKey.get(notice.playerKey());
                NoticeCard card = new NoticeCard(notice, view, y, contentWidth);
                noticeCards.add(card);
                y += card.height + 6;
            }
        } else {
            long now = System.currentTimeMillis();
            for (var rule : snapshot.rules()) {
                var view = viewsByKey.get(rule.playerKey());
                RuleCard card = new RuleCard(rule, view, y, contentWidth, now);
                ruleCards.add(card);
                y += card.height + 6;
            }
        }
        int totalHeight = Math.max(0, y - 6);
        maxScroll = Math.max(0, totalHeight - (viewportBottom - viewportTop));
        targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        lastSyncedOffset = Integer.MIN_VALUE;
        syncCardButtons();
    }

    private void syncCardButtons() {
        int offset = (int) Math.round(scroll);
        if (offset == lastSyncedOffset) return;
        lastSyncedOffset = offset;
        int left = panelLeft + 14;
        for (NoticeCard c : noticeCards) c.position(left, viewportTop + c.y - offset);
        for (RuleCard c : ruleCards) c.position(left, viewportTop + c.y - offset);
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
            for (NoticeCard c : noticeCards) if (c.containsWidget(event.x(), event.y())) return false;
            for (RuleCard c : ruleCards) if (c.containsWidget(event.x(), event.y())) return false;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (draggingScroll) {
            updateScrollFromMouse(event.y());
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override
    public boolean mouseReleased(MouseButtonEvent event) {
        draggingScroll = false;
        return super.mouseReleased(event);
    }

    private void updateScrollFromMouse(double mouseY) {
        int trackH = Math.max(1, viewportBottom - viewportTop);
        double ratio = Math.clamp((mouseY - viewportTop) / trackH, 0.0, 1.0);
        targetScroll = scroll = ratio * maxScroll;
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
        if (lastFrame != 0) {
            double step = Math.min(1.0, (now - lastFrame) / 45_000_000.0);
            scroll += (targetScroll - scroll) * step;
            if (Math.abs(targetScroll - scroll) < 0.25) scroll = targetScroll;
        }
        lastFrame = now;
        syncCardButtons();

        super.extractRenderState(g, mx, my, delta);

        if (!status.getString().isEmpty()) {
            g.text(font, IntegrationSettingsStyle.fit(font, status.getString(), panelWidth - 28),
                    panelLeft + 14, viewportTop - 15, statusColor, false);
        }

        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 36);
        g.enableScissor(left - 2, viewportTop, left + contentWidth + 4, viewportBottom);
        if (tab == Tab.NOTICES) {
            if (noticeCards.isEmpty() && !loading) {
                g.centeredText(font, IntegrationSettingsStyle.fit(font, text("wishlist_notices_empty").getString(), contentWidth),
                        panelLeft + panelWidth / 2, viewportTop + 20, IntegrationSettingsStyle.SECONDARY);
            } else {
                int scrollOffset = (int) Math.round(scroll);
                for (NoticeCard c : noticeCards) {
                    int drawY = viewportTop + c.y - scrollOffset;
                    if (drawY + c.height < viewportTop || drawY > viewportBottom) continue;
                    c.render(g, left, drawY, mx, my, delta);
                }
            }
        } else {
            if (ruleCards.isEmpty() && !loading) {
                g.centeredText(font, IntegrationSettingsStyle.fit(font, text("wishlist_rules_empty").getString(), contentWidth),
                        panelLeft + panelWidth / 2, viewportTop + 20, IntegrationSettingsStyle.SECONDARY);
            } else {
                int scrollOffset = (int) Math.round(scroll);
                for (RuleCard c : ruleCards) {
                    int drawY = viewportTop + c.y - scrollOffset;
                    if (drawY + c.height < viewportTop || drawY > viewportBottom) continue;
                    c.render(g, left, drawY, mx, my, delta);
                }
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

    private static CollectPlayers.ModulePortrait buildPortrait(CollectedPlayerStore.View view) {
        if (view == null) return null;
        var head = view.head() != null ? view.head() : view.skullHead();
        var skin = view.skin() != null ? view.skin() : view.skullSkin();
        var base = head != null ? head : view.tab();
        return (skin != null || base != null) ? new CollectPlayers.ModulePortrait(skin, base) : null;
    }

    private static CollectedPlayerStore.Preview buildFallbackPortrait(CollectedPlayerStore.View view) {
        if (view == null) return null;
        var head = view.head() != null ? view.head() : view.skullHead();
        return head != null ? head : view.tab() != null ? view.tab() : view.skullFace();
    }

    private void drawCachedAvatar(GuiGraphicsExtractor g, CollectPlayers.ModulePortrait portrait,
                                  CollectedPlayerStore.Preview fallback, int x, int y, int size) {
        if (portrait != null && textures.drawLayeredHead(g, portrait, x, y, size)) return;
        if (fallback != null) {
            textures.drawPortrait(g, fallback, x, y, size);
            return;
        }
        IntegrationSettingsStyle.roundedRect(g, x, y, size, size, 4, IntegrationSettingsStyle.MODULE_CARD);
    }

    private static String resolvePlayerLabel(CollectedPlayerStore.View view, String fallback) {
        if (view != null) {
            String display = CollectedDisplayText.label(view.displayName()).getString();
            if (!display.isBlank()) {
                if (!view.names().mainNames().isEmpty() && !view.player().name().isBlank()) {
                    return display + " (" + view.player().name() + ")";
                }
                return display;
            }
        }
        return fallback;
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
        if (textures != null) textures.clear();
    }

    private final class NoticeCard {
        final int y, width, height = 48;
        final Button ackBtn;
        final Button detailBtn;
        final CollectPlayers.ModulePortrait portrait;
        final CollectedPlayerStore.Preview fallbackPortrait;
        final String titleFitted;
        final String metaFitted;

        NoticeCard(CollectionWishlist.Notice notice, CollectedPlayerStore.View view, int y, int width) {
            this.y = y;
            this.width = width;
            this.portrait = buildPortrait(view);
            this.fallbackPortrait = buildFallbackPortrait(view);
            int ackW = Math.min(72, Math.max(48, font.width(text("wishlist_ack")) + 12));
            ackBtn = addWidget(new SettingsButton(0, 0, ackW, 18, text("wishlist_ack"),
                    () -> acknowledgeNotice(notice)));
            ackBtn.active = !mutating;
            if (view != null) {
                int detailW = Math.min(56, Math.max(40, font.width(text("location_open_detail")) + 10));
                detailBtn = addWidget(new SettingsButton(0, 0, detailW, 18, text("location_open_detail"),
                        () -> minecraft.setScreenAndShow(new CollectPlayerDetailsScreen(CollectWishlistScreen.this, serverKey, view))));
            } else {
                detailBtn = null;
            }
            int actionsW = ackBtn.getWidth() + (detailBtn != null ? detailBtn.getWidth() + 4 : 0) + 14;
            int textW = Math.max(1, width - 40 - actionsW);
            String playerLabel = resolvePlayerLabel(view, notice.name());
            String titleLine = playerLabel + "  \u00b7  " + BackendOperationText.wishlistReasonText(notice.reason()).getString();
            this.titleFitted = IntegrationSettingsStyle.fit(font, titleLine, textW);
            String meta = TIME_FMT.format(Instant.ofEpochMilli(notice.at()))
                    + (notice.skinKey() != null ? "  \u00b7  " + text("wishlist_target_skin").getString() : "");
            this.metaFitted = IntegrationSettingsStyle.fit(font, meta, textW);
        }

        void detach() {
            removeWidget(ackBtn);
            if (detailBtn != null) removeWidget(detailBtn);
        }

        void position(int left, int top) {
            int btnY = top + (height - 18) / 2;
            boolean visible = btnY >= viewportTop - 4 && btnY + 18 <= viewportBottom + 4;
            int rightX = left + width - 8;
            if (detailBtn != null) {
                detailBtn.visible = visible;
                detailBtn.setX(rightX - detailBtn.getWidth());
                detailBtn.setY(btnY);
                rightX -= detailBtn.getWidth() + 4;
            }
            ackBtn.visible = visible;
            ackBtn.setX(rightX - ackBtn.getWidth());
            ackBtn.setY(btnY);
        }

        boolean containsWidget(double mx, double my) {
            return (ackBtn.visible && ackBtn.isMouseOver(mx, my))
                    || (detailBtn != null && detailBtn.visible && detailBtn.isMouseOver(mx, my));
        }

        void render(GuiGraphicsExtractor g, int left, int top, int mx, int my, float delta) {
            IntegrationSettingsStyle.roundedRect(g, left, top, width, height, 6, IntegrationSettingsStyle.PATCH_ROW);
            g.fill(left + 2, top + 6, left + 4, top + height - 6, IntegrationSettingsStyle.ACCENT);
            drawCachedAvatar(g, portrait, fallbackPortrait, left + 8, top + 12, 24);
            int textX = left + 40;
            g.text(font, titleFitted, textX, top + 9, IntegrationSettingsStyle.TITLE, false);
            g.text(font, metaFitted, textX, top + 24, IntegrationSettingsStyle.SECONDARY, false);
            if (ackBtn.visible) ackBtn.extractRenderState(g, mx, my, delta);
            if (detailBtn != null && detailBtn.visible) detailBtn.extractRenderState(g, mx, my, delta);
        }
    }

    private final class RuleCard {
        final int y, width, height = 64;
        final Button toggleEnabledBtn, toggleNewSkinsBtn, muteBtn, cooldownBtn, removeBtn;
        final Button[] actionButtons;
        final CollectPlayers.ModulePortrait portrait;
        final CollectedPlayerStore.Preview fallbackPortrait;
        final String titleFitted;
        final String stateFitted;
        final int stateColor;

        RuleCard(CollectionWishlist.Rule rule, CollectedPlayerStore.View view, int y, int width, long now) {
            this.y = y;
            this.width = width;
            this.portrait = buildPortrait(view);
            this.fallbackPortrait = buildFallbackPortrait(view);
            boolean editable = !mutating && (view == null || !view.deleted());
            boolean muted = rule.mutedUntil() > now;

            int gap = 4;
            int innerW = Math.max(1, width - 16);
            int btnW = Math.max(1, (innerW - gap * 4) / 5);

            toggleEnabledBtn = addWidget(new SettingsButton(0, 0, btnW, 18,
                    text(rule.enabled() ? "wishlist_btn_enabled" : "wishlist_btn_paused"),
                    () -> updateRule(rule, rule.newSkins(), !rule.enabled(), rule.mutedUntil(), rule.cooldownMillis())));
            toggleEnabledBtn.setMessage(fitButton(toggleEnabledBtn, toggleEnabledBtn.getMessage()));
            toggleEnabledBtn.active = editable;

            if (rule.newSkinsOnly()) {
                toggleNewSkinsBtn = addWidget(new SettingsButton(0, 0, btnW, 18,
                        text("wishlist_btn_new_only_locked"), () -> { }));
                toggleNewSkinsBtn.setMessage(fitButton(toggleNewSkinsBtn, toggleNewSkinsBtn.getMessage()));
                toggleNewSkinsBtn.active = false;
                toggleNewSkinsBtn.setTooltip(Tooltip.create(text("wishlist_new_only_locked_hint")));
            } else {
                toggleNewSkinsBtn = addWidget(new SettingsButton(0, 0, btnW, 18,
                        text(rule.newSkins() ? "wishlist_btn_new_skin_on" : "wishlist_btn_new_skin_off"),
                        () -> updateRule(rule, !rule.newSkins(), rule.enabled(), rule.mutedUntil(), rule.cooldownMillis())));
                toggleNewSkinsBtn.setMessage(fitButton(toggleNewSkinsBtn, toggleNewSkinsBtn.getMessage()));
                toggleNewSkinsBtn.active = editable;
            }

            muteBtn = addWidget(new SettingsButton(0, 0, btnW, 18,
                    text(muted ? "wishlist_btn_unmute" : "wishlist_btn_mute"),
                    () -> updateRule(rule, rule.newSkins(), rule.enabled(),
                            muted ? 0L : System.currentTimeMillis() + MUTE_DURATION_MS, rule.cooldownMillis())));
            muteBtn.setMessage(fitButton(muteBtn, muteBtn.getMessage()));
            muteBtn.active = editable;

            cooldownBtn = addWidget(new SettingsButton(0, 0, btnW, 18,
                    formatCooldown(rule.cooldownMillis()),
                    () -> updateRule(rule, rule.newSkins(), rule.enabled(),
                            rule.mutedUntil(), nextCooldown(rule.cooldownMillis()))));
            cooldownBtn.setMessage(fitButton(cooldownBtn, cooldownBtn.getMessage()));
            cooldownBtn.active = editable;
            cooldownBtn.setTooltip(Tooltip.create(text("wishlist_cd_hint")));

            removeBtn = addWidget(new SettingsButton(0, 0, Math.max(1, innerW - (btnW + gap) * 4), 18,
                    CommonComponents.GUI_REMOVE, () -> removeRule(rule)));
            removeBtn.setMessage(fitButton(removeBtn, removeBtn.getMessage()));
            removeBtn.active = !mutating;

            actionButtons = new Button[] { toggleEnabledBtn, toggleNewSkinsBtn, muteBtn, cooldownBtn, removeBtn };

            int textW = Math.max(1, width - 48);
            String playerName = resolvePlayerLabel(view, rule.playerKey());
            String scope = text(rule.newSkinsOnly() ? "wishlist_target_new_only"
                    : rule.skinKey() == null ? "wishlist_target_player" : "wishlist_target_skin").getString();
            this.titleFitted = IntegrationSettingsStyle.fit(font, playerName + "  \u00b7  " + scope, textW);

            String stateStr;
            int color;
            if (!rule.enabled()) {
                stateStr = text("wishlist_state_paused").getString();
                color = IntegrationSettingsStyle.MUTED;
            } else if (muted) {
                stateStr = text("wishlist_state_muted", TIME_FMT.format(Instant.ofEpochMilli(rule.mutedUntil()))).getString();
                color = IntegrationSettingsStyle.WARNING;
            } else {
                stateStr = text("wishlist_state_active").getString();
                color = IntegrationSettingsStyle.SUCCESS;
            }
            if (!rule.pendingSkins().isEmpty()) {
                stateStr += "  \u00b7  " + text("wishlist_pending_skins", rule.pendingSkins().size()).getString();
            }
            if (rule.lastNotification() > 0) {
                stateStr += "  \u00b7  " + text("wishlist_last_notified",
                        TIME_FMT.format(Instant.ofEpochMilli(rule.lastNotification()))).getString();
            }
            this.stateFitted = IntegrationSettingsStyle.fit(font, stateStr, textW);
            this.stateColor = color;
        }

        void detach() {
            for (Button b : actionButtons) removeWidget(b);
        }

        void position(int left, int top) {
            int btnY = top + 40;
            boolean visible = btnY >= viewportTop - 4 && btnY + 18 <= viewportBottom + 4;
            int x = left + 8;
            int gap = 4;
            for (Button b : actionButtons) {
                b.visible = visible;
                b.setX(x);
                b.setY(btnY);
                x += b.getWidth() + gap;
            }
        }

        boolean containsWidget(double mx, double my) {
            for (Button b : actionButtons) {
                if (b.visible && b.isMouseOver(mx, my)) return true;
            }
            return false;
        }

        void render(GuiGraphicsExtractor g, int left, int top, int mx, int my, float delta) {
            IntegrationSettingsStyle.roundedRect(g, left, top, width, height, 6, IntegrationSettingsStyle.PATCH_ROW);
            drawCachedAvatar(g, portrait, fallbackPortrait, left + 8, top + 8, 24);
            int textX = left + 40;
            g.text(font, titleFitted, textX, top + 8, IntegrationSettingsStyle.TITLE, false);
            g.text(font, stateFitted, textX, top + 21, stateColor, false);
            for (Button b : actionButtons) {
                if (b.visible) b.extractRenderState(g, mx, my, delta);
            }
        }
    }
}

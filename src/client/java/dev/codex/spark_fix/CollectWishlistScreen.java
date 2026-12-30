// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** Wishlist subscription manager and live-TAB reminder inbox for Collect Players. */
final class CollectWishlistScreen extends CollectionCardScreen {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final long[] COOLDOWN_PRESETS = {
            5L * 60_000L, 15L * 60_000L, 60L * 60_000L, 6L * 60L * 60_000L, 24L * 60L * 60_000L
    };
    private static final long DEFAULT_COOLDOWN = COOLDOWN_PRESETS[0];
    private static final long MUTE_DURATION_MS = 60L * 60_000L;
    private static final CollectionWishlist.Snapshot EMPTY = new CollectionWishlist.Snapshot(List.of(), List.of());

    private enum Tab { NOTICES, RULES }

    private final CollectedPlayerStore.Player focusPlayer;
    private final String focusSkinKey;
    private Tab tab;
    private CollectionWishlist.Snapshot snapshot = EMPTY;
    private SettingsButton noticesTabBtn, rulesTabBtn;
    private Button subPlayerBtn, subNewSkinBtn, subSkinBtn, refreshBtn;
    private long lastWishlistRevision = Long.MIN_VALUE;
    private Map<String, CollectedPlayerStore.View> displayed = Map.of();
    private long nextMuteExpiry = Long.MAX_VALUE;
    private int muteCheckTicks;

    CollectWishlistScreen(Screen parent, String serverKey, CollectedPlayerStore.Player focusPlayer, String focusSkinKey) {
        super(parent, serverKey, "wishlist_title", IntegrationSettingsStyle.Glyph.BELL);
        this.focusPlayer = focusPlayer;
        this.focusSkinKey = focusSkinKey;
        this.tab = focusPlayer != null ? Tab.RULES : Tab.NOTICES;
    }

    @Override protected void init() {
        super.init();
        int left = panelLeft + 14, width = panelWidth - 28;
        int tabWidth = (width - 6) / 2;
        noticesTabBtn = addRenderableWidget(new SettingsButton(left, 38, tabWidth, 20,
                Component.empty(), () -> switchTab(Tab.NOTICES)));
        rulesTabBtn = addRenderableWidget(new SettingsButton(left + tabWidth + 6, 38, width - tabWidth - 6, 20,
                Component.empty(), () -> switchTab(Tab.RULES)));

        viewportTop = 80;
        if (focusPlayer != null) {
            boolean skin = focusSkinKey != null && !focusSkinKey.isBlank();
            int pitch = (width + 4) / (skin ? 3 : 2);
            subPlayerBtn = subscription(left, pitch - 4, "wishlist_sub_player", () -> subscribe(null, true));
            subNewSkinBtn = subscription(left + pitch, skin ? pitch - 4 : width - pitch,
                    "wishlist_sub_new_only", () -> saveRule(() -> collector.setNewSkinWish(
                            serverKey, focusPlayer, true, 0L, DEFAULT_COOLDOWN), true));
            if (skin) subSkinBtn = subscription(left + pitch * 2, width - pitch * 2, "wishlist_sub_skin",
                    () -> subscribe(focusSkinKey, false));
            viewportTop += 24;
        }
        int footer = height - 32;
        int btnWidth = Math.min(118, (width - 6) / 2);
        refreshBtn = addRenderableWidget(new SettingsButton(left, footer, btnWidth, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::loadWishlist));
        addRenderableWidget(new SettingsButton(left + width - btnWidth, footer, btnWidth, 20,
                CommonComponents.GUI_BACK, this::onClose).primary());
        updateSummary();
        rebuildCards();
        if (needsRefresh && !mutating) loadWishlist();
        else updateButtons();
    }

    private Button subscription(int x, int width, String key, Runnable run) {
        var button = addRenderableWidget(new SettingsButton(x, 63, width, 18, text(key), run));
        button.setTooltip(Tooltip.create(text(key + "_hint")));
        return button;
    }

    @Override public void tick() {
        super.tick();
        collector.refreshViews(minecraft);
        if (displayed != collector.displayViews()) rebuildCards();
        if (loading || mutating) return;
        if (lastWishlistRevision != collector.wishlistRevision()) {
            loadWishlist();
        } else if (nextMuteExpiry != Long.MAX_VALUE && ++muteCheckTicks >= 60) {
            muteCheckTicks = 0;
            if (System.currentTimeMillis() >= nextMuteExpiry) loadWishlist();
        }
    }

    private void switchTab(Tab target) {
        if (tab == target) return;
        tab = target;
        resetScroll();
        rebuildCards();
        updateButtons();
    }

    private void loadWishlist() { loadWishlist(null, IntegrationSettingsStyle.SECONDARY); }

    private void loadWishlist(String confirmation, int color) {
        needsRefresh = false;
        lastWishlistRevision = collector.wishlistRevision();
        muteCheckTicks = 0;
        int generation = ++loadRequest;
        loading = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        updateButtons();
        collector.wishlist(serverKey).whenCompleteAsync((snap, error) -> {
            if (generation != loadRequest || minecraft.gui.screen() != this) return;
            loading = false;
            if (error != null) {
                snapshot = EMPTY;
                status = text("wishlist_load_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                snapshot = snap;
                if (focusPlayer == null && snapshot.notices().isEmpty() && !snapshot.rules().isEmpty() && tab == Tab.NOTICES) {
                    tab = Tab.RULES;
                    resetScroll();
                }
                status = text(confirmation == null ? "wishlist_scope_hint" : confirmation);
                statusColor = color;
            }
            updateSummary();
            rebuildCards();
            updateButtons();
        }, minecraft);
    }

    private void updateSummary() {
        noticesTabBtn.setMessage(text("wishlist_tab_notices", snapshot.notices().size()));
        rulesTabBtn.setMessage(text("wishlist_tab_rules", snapshot.rules().size()));
        long now = System.currentTimeMillis();
        nextMuteExpiry = Long.MAX_VALUE;
        boolean player = false, newOnly = false, skin = false;
        for (var rule : snapshot.rules()) {
            long until = rule.mutedUntil();
            if (until > now && until < nextMuteExpiry) nextMuteExpiry = until;
            if (focusPlayer == null || !rule.playerKey().equals(focusPlayer.key())) continue;
            if (rule.newSkinsOnly()) newOnly = true;
            else if (rule.skinKey() == null) player = true;
            else if (rule.skinKey().equals(focusSkinKey)) skin = true;
        }
        if (focusPlayer != null) {
            subPlayerBtn.setMessage(text(player ? "wishlist_sub_player_active" : "wishlist_sub_player"));
            subNewSkinBtn.setMessage(text(newOnly ? "wishlist_sub_new_only_active" : "wishlist_sub_new_only"));
            if (subSkinBtn != null) subSkinBtn.setMessage(text(skin ? "wishlist_sub_skin_active" : "wishlist_sub_skin"));
        }
    }

    private void subscribe(String skin, boolean newSkins) {
        saveRule(() -> collector.setWish(serverKey, focusPlayer, skin, newSkins, true, 0L, DEFAULT_COOLDOWN), true);
    }

    private void updateRule(CollectionWishlist.Rule rule, boolean newSkins, boolean enabled,
                            long mutedUntil, long cooldownMillis) {
        saveRule(() -> collector.updateWish(serverKey, rule.id(), rule.newSkinsOnly() || newSkins,
                enabled, mutedUntil, cooldownMillis), false);
    }

    private void saveRule(Supplier<CompletionStage<?>> operation, boolean switchToRules) {
        mutate(operation, "wishlist_saved", "wishlist_save_failed", IntegrationSettingsStyle.SUCCESS, switchToRules);
    }

    private void removeRule(CollectionWishlist.Rule rule) {
        mutate(() -> collector.removeWish(serverKey, rule.id()),
                "wishlist_removed", "wishlist_save_failed", IntegrationSettingsStyle.SECONDARY, false);
    }

    private void acknowledgeNotice(CollectionWishlist.Notice notice) {
        mutate(() -> collector.acknowledgeWish(serverKey, notice.id()),
                "wishlist_acked", "wishlist_ack_failed", IntegrationSettingsStyle.SUCCESS, false);
    }

    private void mutate(Supplier<CompletionStage<?>> operation, String success, String failure,
                        int color, boolean switchToRules) {
        if (loading || mutating) return;
        mutating = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        updateButtons();
        operation.get().whenCompleteAsync((ignored, error) -> {
            mutating = false;
            if (minecraft.gui.screen() != this) return;
            if (error != null) {
                String code = BackendOperations.errorCode(error);
                if ("WISHLIST_RULE_STALE".equals(code) || "PLAYER_STALE".equals(code)) {
                    loadWishlist();
                } else {
                    status = text(failure, BackendOperationText.errorText(code));
                    statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                    updateButtons();
                }
                return;
            }
            if (switchToRules) {
                tab = Tab.RULES;
                resetScroll();
                rebuildCards();
            }
            loadWishlist(success, color);
        }, minecraft);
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

    private void updateButtons() {
        noticesTabBtn.setSelectedTab(tab == Tab.NOTICES);
        rulesTabBtn.setSelectedTab(tab == Tab.RULES);
        boolean ready = !loading && !mutating;
        refreshBtn.active = ready;
        if (subPlayerBtn != null) subPlayerBtn.active = subNewSkinBtn.active = ready;
        if (subSkinBtn != null) subSkinBtn.active = ready;
        for (Card card : cards) card.updateActivity();
    }

    private void rebuildCards() {
        displayed = collector.displayViews();
        if (tab == Tab.NOTICES) layout.uniform(snapshot.notices().size(), compact() ? 66 : 48);
        else layout.uniform(snapshot.rules().size(), compact() ? 86 : 64);
        replaceCards();
    }

    @Override protected Component emptyMessage() {
        return text(tab == Tab.NOTICES ? "wishlist_notices_empty" : "wishlist_rules_empty");
    }

    @Override protected Card createCard(int index) {
        if (tab == Tab.NOTICES) {
            var notice = snapshot.notices().get(index);
            return new NoticeCard(index, notice, displayed.get(notice.playerKey()));
        }
        var rule = snapshot.rules().get(index);
        return new RuleCard(index, rule, displayed.get(rule.playerKey()));
    }

    private final class NoticeCard extends PlayerCard {
        private final String heading, meta;
        private final Component overflow;

        NoticeCard(int index, CollectionWishlist.Notice notice, CollectedPlayerStore.View view) {
            super(index, view, notice.name(), false, new SettingsButton(0, 0,
                    Math.clamp(font.width(text("wishlist_ack")) + 12, 48, 76), 18, text("wishlist_ack"),
                    () -> acknowledgeNotice(notice)));
            String label = CollectedDisplayText.playerLabel(view, notice.name());
            String title = label + "  ·  " + BackendOperationText.wishlistReasonText(notice.reason()).getString();
            heading = IntegrationSettingsStyle.fit(font, title, textWidth);
            String details = TIME_FMT.format(Instant.ofEpochMilli(notice.at()))
                    + (notice.skinKey() == null ? "" : "  ·  " + text("wishlist_target_skin").getString());
            meta = IntegrationSettingsStyle.fit(font, details, textWidth);
            overflow = title.equals(heading) && meta.equals(details) ? null : Component.literal(title + "\n" + details);
        }

        @Override void updateActivity() { actionButtons[0].active = !loading && !mutating; }

        @Override void draw(GuiGraphicsExtractor g, int mx, int my) {
            background(g, mx, my, compact() ? 8 : 11, false);
            g.text(font, heading, textX, top + 9, IntegrationSettingsStyle.TITLE, false);
            g.text(font, meta, textX, top + 24, IntegrationSettingsStyle.SECONDARY, false);
            if (overflow != null && inViewport(mx, my) && mx >= left && mx < textX + textWidth
                    && my >= top && my < top + 36) showOverflow(g, overflow, mx, my);
        }
    }

    private final class RuleCard extends Card {
        private final String heading, state;
        private final Component overflow;
        private final int stateColor;
        private final boolean editable, newOnly;

        RuleCard(int i, CollectionWishlist.Rule rule, CollectedPlayerStore.View view) {
            super(i, view, rule.playerKey(), false);
            editable = view == null || !view.deleted();
            newOnly = rule.newSkinsOnly();
            boolean muted = rule.mutedUntil() > System.currentTimeMillis();
            int slot = (width - 12) / (compact() ? 3 : 5);
            int endWidth = compact() ? (width - 20) / 2 : slot - 4;
            Button enabled = new SettingsButton(0, 0, slot - 4, 18,
                    text(rule.enabled() ? "wishlist_btn_enabled" : "wishlist_btn_paused"),
                    () -> updateRule(rule, rule.newSkins(), !rule.enabled(), rule.mutedUntil(), rule.cooldownMillis()));
            Button skins = new SettingsButton(0, 0, slot - 4, 18,
                    text(newOnly ? "wishlist_btn_new_only_locked" :
                            rule.newSkins() ? "wishlist_btn_new_skin_on" : "wishlist_btn_new_skin_off"),
                    () -> updateRule(rule, !rule.newSkins(), rule.enabled(), rule.mutedUntil(), rule.cooldownMillis()));
            if (newOnly) skins.setTooltip(Tooltip.create(text("wishlist_new_only_locked_hint")));
            Button mute = new SettingsButton(0, 0, compact() ? width - 16 - slot * 2 : slot - 4, 18,
                    text(muted ? "wishlist_btn_unmute" : "wishlist_btn_mute"),
                    () -> updateRule(rule, rule.newSkins(), rule.enabled(),
                            muted ? 0L : System.currentTimeMillis() + MUTE_DURATION_MS, rule.cooldownMillis()));
            Button cooldown = new SettingsButton(0, 0, endWidth, 18, formatCooldown(rule.cooldownMillis()),
                    () -> updateRule(rule, rule.newSkins(), rule.enabled(), rule.mutedUntil(), nextCooldown(rule.cooldownMillis())));
            cooldown.setTooltip(Tooltip.create(text("wishlist_cd_hint")));
            Button remove = new SettingsButton(0, 0, compact() ? width - 20 - endWidth : width - 16 - slot * 4,
                    18, CommonComponents.GUI_REMOVE, () -> removeRule(rule));
            actionButtons = new Button[]{enabled, skins, mute, cooldown, remove};

            int textWidth = width - 49;
            String name = CollectedDisplayText.playerLabel(view, rule.playerKey());
            String scope = text(newOnly ? "wishlist_target_new_only"
                    : rule.skinKey() == null ? "wishlist_target_player" : "wishlist_target_skin").getString();
            String title = name + "  ·  " + scope;
            heading = IntegrationSettingsStyle.fit(font, title, textWidth);
            String details;
            if (!rule.enabled()) {
                details = text("wishlist_state_paused").getString();
                stateColor = IntegrationSettingsStyle.MUTED;
            } else if (muted) {
                details = text("wishlist_state_muted", TIME_FMT.format(Instant.ofEpochMilli(rule.mutedUntil()))).getString();
                stateColor = IntegrationSettingsStyle.WARNING;
            } else {
                details = text("wishlist_state_active").getString();
                stateColor = IntegrationSettingsStyle.SUCCESS;
            }
            if (!rule.pendingSkins().isEmpty()) details += "  ·  " + text("wishlist_pending_skins", rule.pendingSkins().size()).getString();
            if (rule.lastNotification() > 0) details += "  ·  " + text("wishlist_last_notified",
                    TIME_FMT.format(Instant.ofEpochMilli(rule.lastNotification()))).getString();
            state = IntegrationSettingsStyle.fit(font, details, textWidth);
            overflow = title.equals(heading) && state.equals(details) ? null : Component.literal(title + "\n" + details);
        }

        @Override void updateActivity() {
            boolean ready = !loading && !mutating;
            for (Button action : actionButtons) action.active = ready && editable;
            if (newOnly) actionButtons[1].active = false;
            actionButtons[4].active = ready; // Deleted players can still be unsubscribed.
        }

        @Override void positionButtons() {
            int x = left + 8, y = top + 40;
            for (int i = 0; i < actionButtons.length; i++) {
                if (i == 3 && compact()) {
                    x = left + 8;
                    y += 22;
                }
                Button button = actionButtons[i];
                position(button, x, y);
                x += button.getWidth() + 4;
            }
        }

        @Override void draw(GuiGraphicsExtractor g, int mx, int my) {
            background(g, mx, my, 7, false);
            g.text(font, heading, textX, top + 8, IntegrationSettingsStyle.TITLE, false);
            g.text(font, state, textX, top + 21, stateColor, false);
            if (overflow != null && inViewport(mx, my) && mx >= left && mx < left + width && my >= top && my < top + 36) {
                showOverflow(g, overflow, mx, my);
            }
        }
    }
}

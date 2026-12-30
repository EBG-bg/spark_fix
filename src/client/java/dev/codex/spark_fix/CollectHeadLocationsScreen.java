// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import dev.codex.spark_fix.CollectedHeadLocations.Sighting;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import static dev.codex.spark_fix.CollectPlayersScreen.text;
import static dev.codex.spark_fix.HeadLocationIndex.coords;

/** Lists last observed head storage sightings and manages optional world block highlighting. */
final class CollectHeadLocationsScreen extends CollectionCardScreen {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private final String filterPlayerKey;
    private boolean onlyFilterPlayer;
    private String query = "";
    private HeadLocationIndex index;
    private String selectedSightingId;
    private EditBox searchBox;
    private Button scopeBtn, refreshBtn, clearHighlightBtn;

    CollectHeadLocationsScreen(Screen parent, String serverKey, String filterPlayerKey) {
        super(parent, serverKey, "location_title", IntegrationSettingsStyle.Glyph.MAP);
        this.filterPlayerKey = filterPlayerKey;
        onlyFilterPlayer = filterPlayerKey != null && !filterPlayerKey.isBlank();
    }

    @Override protected void init() {
        super.init();
        int left = panelLeft + 14, width = panelWidth - 28;
        int searchWidth = width;
        if (filterPlayerKey != null && !filterPlayerKey.isBlank()) {
            int scopeWidth = Math.min(width / 2, Math.max(80, 18 + Math.max(
                    font.width(text("location_scope_player")), font.width(text("location_scope_all")))));
            searchWidth -= scopeWidth + 6;
            scopeBtn = addRenderableWidget(new SettingsButton(left + searchWidth + 6, 38, scopeWidth, 20,
                    scopeLabel(), () -> {
                onlyFilterPlayer = !onlyFilterPlayer;
                scopeBtn.setMessage(scopeLabel());
                resetScroll();
                rebuildCards();
            }));
        }
        searchBox = addRenderableWidget(new SettingsSearchBox(font, left, 38, searchWidth, 20, text("location_search")));
        searchBox.setMaxLength(128);
        searchBox.setValue(query);
        searchBox.setResponder(value -> {
            query = value;
            resetScroll();
            rebuildCards();
        });

        viewportTop = 80;
        int footer = height - 32;
        int buttonWidth = Math.min(126, (width - 12) / 3);
        refreshBtn = addRenderableWidget(new SettingsButton(left, footer, buttonWidth, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::loadLocations));
        clearHighlightBtn = addRenderableWidget(new SettingsButton(left + buttonWidth + 6, footer, buttonWidth, 20,
                text("location_clear_highlight"), () -> selectHighlight(null)));
        addRenderableWidget(new SettingsButton(left + width - buttonWidth, footer, buttonWidth, 20,
                CommonComponents.GUI_BACK, this::onClose).primary());
        rebuildCards();
        if (needsRefresh && !mutating) loadLocations();
        else updateButtons();
    }

    private Component scopeLabel() {
        return text(onlyFilterPlayer ? "location_scope_player" : "location_scope_all");
    }

    private void loadLocations() {
        needsRefresh = false;
        int generation = ++loadRequest;
        loading = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        updateButtons();
        var views = collector.displayViews();
        collector.headLocations(serverKey)
                .thenApplyAsync(rows -> new HeadLocationIndex(rows, views, () -> generation == loadRequest),
                        Util.backgroundExecutor())
                .whenCompleteAsync((result, error) -> {
                    if (generation != loadRequest || minecraft.gui.screen() != this) return;
                    loading = false;
                    if (error != null) {
                        index = null;
                        status = text("location_load_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                        statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                    } else {
                        index = result;
                        selectedSightingId = collector.selectedLocationId();
                        status = index.size() == 0 ? text("location_open_hint_empty") : text("location_summary", index.size());
                        statusColor = IntegrationSettingsStyle.SECONDARY;
                    }
                    rebuildCards();
                    updateButtons();
                }, minecraft);
    }

    private void selectHighlight(String id) {
        if (loading || mutating) return;
        mutating = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT_INK;
        updateButtons();
        collector.selectHeadLocation(serverKey, id).whenCompleteAsync((selected, error) -> {
            mutating = false;
            if (minecraft.gui.screen() != this) return;
            selectedSightingId = collector.selectedLocationId();
            if (error != null) {
                String code = BackendOperations.errorCode(error);
                if ("LOCATION_STALE".equals(code)) {
                    loadLocations();
                    return;
                }
                status = text("location_select_failed", BackendOperationText.errorText(code));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else if (selected == null) {
                status = text("location_cleared");
                statusColor = IntegrationSettingsStyle.SECONDARY;
            } else if (collector.headHighlightTarget() != null) {
                status = text("location_selected_active", coords(selected.place()));
                statusColor = IntegrationSettingsStyle.SUCCESS;
            } else {
                status = !collector.isLive() || minecraft.level == null ? text("location_selected_offline")
                        : text("location_selected_other_dim", selected.place().dimension());
                statusColor = IntegrationSettingsStyle.WARNING;
            }
            updateButtons();
        }, minecraft);
    }

    private void updateButtons() {
        refreshBtn.active = !loading && !mutating;
        clearHighlightBtn.active = refreshBtn.active && selectedSightingId != null;
        for (Card card : cards) card.updateActivity();
    }

    private void rebuildCards() {
        String key = onlyFilterPlayer ? filterPlayerKey : null;
        if (index == null) layout.uniform(0, 0);
        else index.filter(query, key, key == null ? null : collector.displayView(key), compact(), layout);
        replaceCards();
    }

    @Override protected Component emptyMessage() {
        return index == null || index.size() == 0 ? text("location_empty") : text("no_matches");
    }

    @Override protected Card createCard(int i) { return new LocationCard(i, index.get(i)); }

    private Button highlightButton(Sighting sighting) {
        var label = text("location_highlight");
        int width = Math.clamp(12 + Math.max(font.width(label), font.width(text("location_unhighlight"))), 54, 86);
        var button = new SettingsButton(0, 0, width, 18, label,
                () -> selectHighlight(sighting.id().equals(selectedSightingId) ? null : sighting.id()));
        if (sighting.place().x() == null) button.setTooltip(Tooltip.create(text("location_no_coords_hint")));
        else if (sighting.place().inferredPosition()) button.setTooltip(Tooltip.create(text("location_inferred_hint")));
        return button;
    }

    private final class LocationCard extends PlayerCard {
        private final Sighting sighting;
        private final String header, position, info, warning, slot;
        private final Component overflow;
        private boolean selected;

        LocationCard(int i, HeadLocationIndex.Row row) {
            super(i, row.owner().view(), row.owner().name(), true, highlightButton(row.sighting()));
            sighting = row.sighting();
            var place = sighting.place();
            var kind = BackendOperationText.headLocationKindText(place.kind()).getString();
            String name = row.owner().name() + "  ·  " + kind + (place.count() > 1 ? " ×" + place.count() : "");
            String dimension = place.dimension();
            if (dimension.startsWith("minecraft:")) dimension = dimension.substring("minecraft:".length());
            String coordinates = place.x() == null ? text("location_coords_unknown").getString()
                    : coords(place) + "  ·  " + dimension;
            String slotText = text("location_slot", place.slot()).getString();
            String label = place.label() == null || place.label().isBlank() ? "" : "  ·  " + place.label();
            String seen = TIME_FMT.format(Instant.ofEpochMilli(sighting.lastSeen()));
            String details = compact() ? seen + label
                    : text("location_last_seen", seen).getString() + label + "  ·  " + slotText;
            int slotWidth = width - 22;
            for (Button button : actionButtons) slotWidth -= button.getWidth() + 4;
            slot = compact() ? IntegrationSettingsStyle.fit(font, slotText, slotWidth) : "";
            String inferred = place.inferredPosition() ? text("location_inferred_badge").getString() : "";
            header = IntegrationSettingsStyle.fit(font, name, textWidth);
            position = IntegrationSettingsStyle.fit(font, coordinates, textWidth);
            info = IntegrationSettingsStyle.fit(font, details, textWidth);
            warning = IntegrationSettingsStyle.fit(font, inferred, textWidth);
            overflow = name.equals(header) && coordinates.equals(position) && details.equals(info) && inferred.equals(warning)
                    && (!compact() || slotText.equals(slot)) ? null
                    : Component.literal(name + "\n" + coordinates + "\n" + details + (compact() ? "\n" + slotText : "")
                            + (inferred.isEmpty() ? "" : "\n" + inferred));
        }

        @Override void updateActivity() {
            var action = actionButtons[0];
            action.active = !loading && !mutating && sighting.place().x() != null;
            boolean active = sighting.id().equals(selectedSightingId);
            if (selected != active) {
                selected = active;
                action.setMessage(text(selected ? "location_unhighlight" : "location_highlight"));
            }
        }

        @Override void draw(GuiGraphicsExtractor g, int mx, int my) {
            background(g, mx, my, 10, selected);
            if (selected) g.fill(left + 2, top + 6, left + 4, top + height - 6, IntegrationSettingsStyle.ACCENT);
            g.text(font, header, textX, top + 7, IntegrationSettingsStyle.TITLE, false);
            g.text(font, position, textX, top + 20, selected ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.ACCENT_INK, false);
            g.text(font, info, textX, top + 33, selected ? IntegrationSettingsStyle.MUTED : IntegrationSettingsStyle.SECONDARY, false);
            if (!warning.isEmpty()) g.text(font, warning, textX, top + 46, IntegrationSettingsStyle.WARNING, false);
            if (!slot.isEmpty()) g.text(font, slot, left + 9, top + height - 19, IntegrationSettingsStyle.MUTED, false);
            if (overflow != null && inViewport(mx, my) && mx >= left && mx < textX + textWidth
                    && my >= top && my < top + height && (my < top + height - 25 || mx < actionButtons[0].getX())) {
                showOverflow(g, overflow, mx, my);
            }
        }
    }
}

package dev.codex.spark_fix;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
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
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

import static dev.codex.spark_fix.CollectPlayersScreen.text;

/** Lists last observed head storage sightings and manages optional world block highlighting. */
final class CollectHeadLocationsScreen extends Screen {
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());

    private final Screen parent;
    private final String serverKey;
    private final String filterPlayerKey;
    private final CollectPlayers collector = CollectPlayers.get();
    private CollectedPlayerTextures textures;
    private boolean onlyFilterPlayer;
    private String query = "";
    private List<CollectedHeadLocations.Sighting> sightings = List.of();
    private final List<Card> cards = new ArrayList<>();
    private Map<String, CollectedPlayerStore.View> viewsByKey = Map.of();
    private String selectedSightingId;
    private EditBox searchBox;
    private Button scopeBtn, refreshBtn, clearHighlightBtn;
    private Component status = Component.empty();
    private int statusColor = IntegrationSettingsStyle.SECONDARY;
    private boolean loading;
    private boolean mutating;
    private int loadRequest;
    private int panelLeft, panelWidth, viewportTop, viewportBottom, maxScroll;
    private double scroll, targetScroll;
    private long lastFrame;
    private boolean draggingScroll;

    CollectHeadLocationsScreen(Screen parent, String serverKey, String filterPlayerKey) {
        super(text("location_title"));
        this.parent = parent;
        this.serverKey = serverKey;
        this.filterPlayerKey = filterPlayerKey;
        this.onlyFilterPlayer = filterPlayerKey != null && !filterPlayerKey.isBlank();
        var active = collector.headHighlightTarget();
        this.selectedSightingId = active == null ? null : active.id();
    }

    @Override
    protected void init() {
        clearWidgets();
        cards.clear();
        draggingScroll = false;
        if (textures == null) textures = new CollectedPlayerTextures(minecraft);
        panelWidth = Math.min(620, Math.max(240, width - 24));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);

        if (filterPlayerKey != null && !filterPlayerKey.isBlank()) {
            int scopeWidth = Math.min(contentWidth / 2, Math.max(96,
                    Math.max(font.width(text("location_scope_player")), font.width(text("location_scope_all"))) + 18));
            int searchWidth = Math.max(1, contentWidth - scopeWidth - 6);
            searchBox = addRenderableWidget(new SettingsSearchBox(font, left, 38, searchWidth, 20,
                    text("location_search"), text("location_search")));
            scopeBtn = addRenderableWidget(new SettingsButton(left + searchWidth + 6, 38, scopeWidth, 20,
                    scopeLabel(), () -> {
                onlyFilterPlayer = !onlyFilterPlayer;
                scopeBtn.setMessage(scopeLabel());
                targetScroll = scroll = 0;
                rebuildCards();
            }));
        } else {
            scopeBtn = null;
            searchBox = addRenderableWidget(new SettingsSearchBox(font, left, 38, contentWidth, 20,
                    text("location_search"), text("location_search")));
        }
        searchBox.setMaxLength(128);
        searchBox.setValue(query);
        searchBox.setResponder(value -> {
            query = value;
            targetScroll = scroll = 0;
            rebuildCards();
        });

        viewportTop = 80;
        viewportBottom = Math.max(viewportTop + 24, height - 42);
        int footerY = height - 30;
        int gap = 6;
        int btnWidth = Math.max(1, Math.min(126, (contentWidth - gap * 2) / 3));
        refreshBtn = addRenderableWidget(new SettingsButton(left, footerY, btnWidth, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::loadLocations));
        clearHighlightBtn = addRenderableWidget(new SettingsButton(left + btnWidth + gap, footerY, btnWidth, 20,
                text("location_clear_highlight"), this::clearHighlight));
        addRenderableWidget(new SettingsButton(left + contentWidth - btnWidth, footerY, btnWidth, 20,
                CommonComponents.GUI_BACK, this::onClose));

        indexViews();
        loadLocations();
    }

    @Override
    protected void repositionElements() {
        rebuildWidgets();
    }

    private Component scopeLabel() {
        return text(onlyFilterPlayer ? "location_scope_player" : "location_scope_all");
    }

    private void indexViews() {
        var map = new HashMap<String, CollectedPlayerStore.View>();
        for (var view : collector.views()) {
            map.put(view.player().key(), view);
            if (view.headOwner() != null) map.put(view.headOwner().key(), view);
        }
        viewsByKey = map;
    }

    private void loadLocations() {
        if (loading) return;
        indexViews();
        int generation = ++loadRequest;
        loading = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.headLocations(serverKey).whenComplete((list, error) -> minecraft.execute(() -> {
            if (generation != loadRequest || minecraft.gui.screen() != this) return;
            loading = false;
            if (error != null) {
                sightings = List.of();
                status = text("location_load_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                sightings = list == null ? List.of() : list;
                var active = collector.headHighlightTarget();
                if (active != null) selectedSightingId = active.id();
                else if (selectedSightingId != null && sightings.stream().noneMatch(s -> s.id().equals(selectedSightingId))) {
                    selectedSightingId = null;
                }
                if (sightings.isEmpty()) {
                    status = text("location_empty");
                    statusColor = IntegrationSettingsStyle.SECONDARY;
                } else {
                    status = text("location_summary", sightings.size());
                    statusColor = IntegrationSettingsStyle.SECONDARY;
                }
            }
            rebuildCards();
            updateButtons();
        }));
    }

    private void selectHighlight(CollectedHeadLocations.Sighting sighting) {
        if (mutating || sighting == null || sighting.place().x() == null) return;
        boolean clear = Objects.equals(selectedSightingId, sighting.id());
        mutating = true;
        status = Component.translatable("config.spark_fix.operation.running");
        statusColor = IntegrationSettingsStyle.ACCENT;
        updateButtons();
        collector.selectHeadLocation(serverKey, clear ? null : sighting.id()).whenComplete((selected, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            mutating = false;
            if (error != null) {
                String code = BackendOperations.errorCode(error);
                status = text("location_select_failed", BackendOperationText.errorText(code));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
                if ("LOCATION_STALE".equalsIgnoreCase(code)) {
                    selectedSightingId = null;
                    loadLocations();
                    return;
                }
            } else if (selected == null) {
                selectedSightingId = null;
                status = text("location_cleared");
                statusColor = IntegrationSettingsStyle.SECONDARY;
            } else {
                selectedSightingId = selected.id();
                var liveTarget = collector.headHighlightTarget();
                if (liveTarget != null && liveTarget.id().equals(selected.id())) {
                    status = text("location_selected_active", formatCoords(selected.place()));
                    statusColor = IntegrationSettingsStyle.SUCCESS;
                } else if (!collector.isLive() || minecraft.level == null) {
                    status = text("location_selected_offline");
                    statusColor = IntegrationSettingsStyle.WARNING;
                } else {
                    status = text("location_selected_other_dim", selected.place().dimension());
                    statusColor = IntegrationSettingsStyle.WARNING;
                }
            }
            rebuildCards();
            updateButtons();
        }));
    }

    private void clearHighlight() {
        if (mutating) return;
        mutating = true;
        updateButtons();
        collector.selectHeadLocation(serverKey, null).whenComplete((ignored, error) -> minecraft.execute(() -> {
            if (minecraft.gui.screen() != this) return;
            mutating = false;
            selectedSightingId = null;
            if (error != null) {
                status = text("location_select_failed", BackendOperationText.errorText(BackendOperations.errorCode(error)));
                statusColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else {
                status = text("location_cleared");
                statusColor = IntegrationSettingsStyle.SECONDARY;
            }
            rebuildCards();
            updateButtons();
        }));
    }

    private void openPlayerDetails(CollectedPlayerStore.View view) {
        if (view == null) return;
        minecraft.setScreenAndShow(new CollectPlayerDetailsScreen(this, serverKey, view));
    }

    private void updateButtons() {
        if (refreshBtn != null) refreshBtn.active = !loading && !mutating;
        if (clearHighlightBtn != null) {
            clearHighlightBtn.active = !mutating && (selectedSightingId != null || collector.headHighlightTarget() != null);
        }
    }

    private void rebuildCards() {
        for (Card c : cards) c.detach();
        cards.clear();
        String needle = query.strip().toLowerCase(Locale.ROOT);
        CollectionAliases.Query aliasQuery = CollectPlayers.playerSearch(query);
        int contentWidth = Math.max(1, panelWidth - 36);
        int y = 0;
        for (var sighting : sightings) {
            if (onlyFilterPlayer && filterPlayerKey != null && !matchesFilterPlayer(sighting)) continue;
            var view = viewsByKey.get(sighting.playerKey());
            String playerName = playerDisplayName(sighting, view);
            if (!needle.isEmpty() && !matchesQuery(sighting, view, aliasQuery, playerName, needle)) continue;
            Card card = new Card(sighting, view, playerName, y, contentWidth);
            cards.add(card);
            y += card.height + 6;
        }
        int totalHeight = Math.max(0, y - 6);
        maxScroll = Math.max(0, totalHeight - (viewportBottom - viewportTop));
        targetScroll = Math.clamp(targetScroll, 0, maxScroll);
        scroll = Math.clamp(scroll, 0, maxScroll);
        syncCardButtons();
    }

    private boolean matchesFilterPlayer(CollectedHeadLocations.Sighting sighting) {
        if (filterPlayerKey.equals(sighting.playerKey())) return true;
        var view = viewsByKey.get(filterPlayerKey);
        if (view == null) return false;
        if (view.player().key().equals(sighting.playerKey())) return true;
        return view.headOwner() != null && view.headOwner().key().equals(sighting.playerKey());
    }

    private static String playerDisplayName(CollectedHeadLocations.Sighting sighting, CollectedPlayerStore.View view) {
        if (view != null) {
            String display = CollectedDisplayText.label(view.displayName()).getString();
            if (!display.isBlank()) {
                if (!view.names().mainNames().isEmpty() && !view.player().name().isBlank()) {
                    return display + " (" + view.player().name() + ")";
                }
                return display;
            }
        }
        return sighting.playerKey();
    }

    private static boolean matchesQuery(CollectedHeadLocations.Sighting sighting, CollectedPlayerStore.View view,
                                        CollectionAliases.Query aliasQuery, String playerName, String needle) {
        if (view != null && aliasQuery.matches(view)) return true;
        var p = sighting.place();
        return playerName.toLowerCase(Locale.ROOT).contains(needle)
                || sighting.playerKey().toLowerCase(Locale.ROOT).contains(needle)
                || p.dimension().toLowerCase(Locale.ROOT).contains(needle)
                || (p.label() != null && p.label().toLowerCase(Locale.ROOT).contains(needle))
                || p.slot().toLowerCase(Locale.ROOT).contains(needle)
                || formatCoords(p).toLowerCase(Locale.ROOT).contains(needle);
    }

    private static String formatCoords(CollectedHeadLocations.Place place) {
        if (place.x() == null) return "";
        return place.x() + ", " + place.y() + ", " + place.z();
    }

    private void syncCardButtons() {
        int left = panelLeft + 14;
        for (Card c : cards) c.position(left, viewportTop + c.y - (int) Math.round(scroll));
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
            for (Card c : cards) {
                if (c.containsWidget(event.x(), event.y())) return false;
            }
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
                    panelLeft + 14, 63, statusColor, false);
        }

        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 36);
        g.enableScissor(left - 2, viewportTop, left + contentWidth + 4, viewportBottom);
        if (cards.isEmpty() && !loading) {
            Component empty = sightings.isEmpty() ? text("location_empty") : text("no_matches");
            g.centeredText(font, IntegrationSettingsStyle.fit(font, empty.getString(), contentWidth),
                    panelLeft + panelWidth / 2, viewportTop + 20, IntegrationSettingsStyle.SECONDARY);
        } else {
            for (Card c : cards) {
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
        if (textures != null) textures.clear();
    }

    private final class Card {
        final CollectedHeadLocations.Sighting sighting;
        final CollectedPlayerStore.View view;
        final String playerName;
        final int y;
        final int width;
        final int height;
        final Button highlightBtn;
        final Button detailBtn;

        Card(CollectedHeadLocations.Sighting sighting, CollectedPlayerStore.View view, String playerName, int y, int width) {
            this.sighting = sighting;
            this.view = view;
            this.playerName = playerName;
            this.y = y;
            this.width = width;
            this.height = sighting.place().inferredPosition() ? 66 : 54;

            boolean isSelected = Objects.equals(selectedSightingId, sighting.id());
            boolean hasCoords = sighting.place().x() != null;
            int btnH = 18;
            int highlightW = Math.min(82, Math.max(58, font.width(text(isSelected ? "location_unhighlight" : "location_highlight")) + 12));
            highlightBtn = addWidget(new SettingsButton(0, 0, highlightW, btnH,
                    text(isSelected ? "location_unhighlight" : "location_highlight"),
                    () -> selectHighlight(sighting)));
            highlightBtn.active = !mutating && hasCoords;
            if (!hasCoords) {
                highlightBtn.setTooltip(Tooltip.create(text("location_no_coords_hint")));
            } else if (sighting.place().inferredPosition()) {
                highlightBtn.setTooltip(Tooltip.create(text("location_inferred_hint")));
            }

            if (view != null) {
                int detailW = Math.min(54, Math.max(40, font.width(text("location_open_detail")) + 10));
                detailBtn = addWidget(new SettingsButton(0, 0, detailW, btnH,
                        text("location_open_detail"), () -> openPlayerDetails(view)));
            } else {
                detailBtn = null;
            }
        }

        void detach() {
            removeWidget(highlightBtn);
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
            highlightBtn.visible = visible;
            highlightBtn.setX(rightX - highlightBtn.getWidth());
            highlightBtn.setY(btnY);
        }

        boolean containsWidget(double mx, double my) {
            return (highlightBtn.visible && highlightBtn.isMouseOver(mx, my))
                    || (detailBtn != null && detailBtn.visible && detailBtn.isMouseOver(mx, my));
        }

        void render(GuiGraphicsExtractor g, int left, int top, int mx, int my, float delta) {
            boolean isSelected = Objects.equals(selectedSightingId, sighting.id());
            int bg = isSelected ? IntegrationSettingsStyle.LIST_ROW_SELECTED : IntegrationSettingsStyle.PATCH_ROW;
            IntegrationSettingsStyle.roundedRect(g, left, top, width, height, 6, bg);
            if (isSelected) {
                g.fill(left + 2, top + 6, left + 4, top + height - 6, IntegrationSettingsStyle.ACCENT);
            }

            int avatarX = left + 8;
            int avatarY = top + 9;
            int avatarSize = 24;
            if (view != null) {
                var head = view.skullHead() != null ? view.skullHead() : view.head();
                var skin = view.skullSkin() != null ? view.skullSkin() : view.skin();
                var portrait = new CollectPlayers.ModulePortrait(skin, head != null ? head : view.tab());
                if (!textures.drawLayeredHead(g, portrait, avatarX, avatarY, avatarSize)) {
                    var fallback = head != null ? head : view.skullFace() != null ? view.skullFace() : view.tab();
                    if (fallback != null) textures.drawPortrait(g, fallback, avatarX, avatarY, avatarSize);
                }
            } else {
                IntegrationSettingsStyle.roundedRect(g, avatarX, avatarY, avatarSize, avatarSize, 4,
                        IntegrationSettingsStyle.MODULE_CARD);
            }

            int textX = avatarX + avatarSize + 8;
            int actionsW = highlightBtn.getWidth() + (detailBtn != null ? detailBtn.getWidth() + 4 : 0) + 14;
            int textW = Math.max(1, width - (textX - left) - actionsW);

            var place = sighting.place();
            String kindStr = BackendOperationText.headLocationKindText(place.kind()).getString();
            String header = playerName + "  ·  " + kindStr + (place.count() > 1 ? " ×" + place.count() : "");
            g.text(font, IntegrationSettingsStyle.fit(font, header, textW), textX, top + 7,
                    IntegrationSettingsStyle.TITLE, false);

            String coords = place.x() == null
                    ? text("location_coords_unknown").getString()
                    : formatCoords(place) + "  ·  " + place.dimension();
            String containerPart = (place.label() != null && !place.label().isBlank() ? place.label() + " · " : "")
                    + text("location_slot", place.slot()).getString();
            String line2 = coords + "  ·  " + containerPart;
            g.text(font, IntegrationSettingsStyle.fit(font, line2, textW), textX, top + 20,
                    IntegrationSettingsStyle.SECONDARY, false);

            String seenLine = text("location_last_seen", TIME_FMT.format(Instant.ofEpochMilli(sighting.lastSeen()))).getString();
            g.text(font, IntegrationSettingsStyle.fit(font, seenLine, textW), textX, top + 33,
                    IntegrationSettingsStyle.MUTED, false);

            if (place.inferredPosition()) {
                g.text(font, IntegrationSettingsStyle.fit(font, text("location_inferred_badge").getString(), textW),
                        textX, top + 46, IntegrationSettingsStyle.WARNING, false);
            }

            if (highlightBtn.visible) highlightBtn.extractRenderState(g, mx, my, delta);
            if (detailBtn != null && detailBtn.visible) detailBtn.extractRenderState(g, mx, my, delta);
        }
    }
}

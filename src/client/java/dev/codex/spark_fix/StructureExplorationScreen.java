// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import dev.codex.spark_fix.ExplorationIndex.Filter;
import dev.codex.spark_fix.ExplorationIndex.Row;
import dev.codex.spark_fix.StructureExploration.Entry;
import dev.codex.spark_fix.StructureExploration.Status;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.locale.Language;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static dev.codex.spark_fix.IntegrationSettingsStyle.*;

/** Persistent per-world/dimension exploration checklist for Structure Finder detections. */
final class StructureExplorationScreen extends SettingsListScreen {
    private static final String PREFIX = "gui.spark_fix.structure_finder.exploration_";
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final String SAVE = "structure.exploration_save";
    private static final Filter[] FILTERS = Filter.values();
    private static final int ROW_HEIGHT = 28;
    private final Screen parent;
    private final List<EntryCard> cards = new ArrayList<>();
    private final List<SettingsButton> tabs = new ArrayList<>();
    private final List<RowButton> spareSelectors = new ArrayList<>();
    private final Map<String, SiteKind> types = new HashMap<>();
    private final Map<String, Badge> badges = new HashMap<>();
    private final EmptyState empty = new EmptyState();
    private Filter filter = Filter.ALL;
    private String query = "";
    private StructureExploration book;
    private StructureExploration.Target target;
    private ExplorationIndex index = new ExplorationIndex(List.of(), Map.of());
    private long revision = -1;
    private Language language;
    private int selected = -1;
    private Details details;
    private Button refreshBtn, retrySaveBtn;
    private EditBox searchBox;
    private int left, right, listRight, detailLeft, statusX, statusY, offset;
    private boolean split;
    private Component status;
    private FormattedCharSequence heading, statusLine;
    private boolean statusClipped;
    private int statusColor;
    private boolean loading, mutating, showingUnsavedBanner;
    private BackendOperations.State lastSaveState;
    private int loadRequest;

    StructureExplorationScreen(Screen parent) {
        super(text("title"));
        this.parent = parent;
    }

    private static Component text(String suffix, Object... args) {
        return Component.translatable(PREFIX + suffix, args);
    }

    @Override
    protected void init() {
        Anchor anchor = anchor();
        cards.clear();
        tabs.clear();
        spareSelectors.clear();
        types.clear();
        badges.clear();
        details = null;
        lastSaveState = null;
        panelWidth = Math.min(680, width - (width < 400 ? 12 : 24));
        panelLeft = (width - panelWidth) / 2;
        left = panelLeft + 14;
        right = panelLeft + panelWidth - 14;
        int inner = right - left;
        split = inner >= 474 && height >= 292;
        viewportTop = split ? 70 : 102;
        viewportBottom = height - 43;
        if (split) {
            int available = viewportBottom - viewportTop;
            int slots = (available + 4) / 34;
            wheelStep = Math.min(38, (available - ROW_HEIGHT) / (slots - 1));
            viewportBottom = viewportTop + (slots - 1) * wheelStep + ROW_HEIGHT;
        } else wheelStep = 38;
        detailLeft = right - Math.clamp(inner / 2 - 18, 218, 276);
        listRight = split ? detailLeft - 20 : right - 6;
        int titleWidth = Math.min(inner - 21, font.width(title));
        heading = visual(fit(font, title.getString(), titleWidth));
        statusX = split ? left + 38 + titleWidth : left;
        statusY = split ? 21 : 86;

        int tabsWidth = 12;
        for (Filter item : FILTERS) tabsWidth += font.width(label(item)) + 16;
        tabsWidth = split ? Math.min(tabsWidth, inner - 152) : inner;
        int fieldWidth = split ? inner - tabsWidth - 12 : inner;
        searchBox = addRenderableWidget(new SettingsSearchBox(font, left + 21, 36, fieldWidth - 21, 21, text("search")));
        searchBox.setMaxLength(128);
        searchBox.setValue(query);
        searchBox.setResponder(value -> {
            if (value.equals(query)) return;
            query = value;
            updateFilter();
        });

        int x = right - tabsWidth, extra = tabsWidth - 12;
        for (Filter item : FILTERS) extra -= font.width(label(item));
        for (Filter item : FILTERS) {
            int padding = extra / (FILTERS.length - item.ordinal());
            int w = font.width(label(item)) + padding;
            var tab = addRenderableWidget(new SettingsButton(x, split ? 37 : 61, w, 20, label(item), () -> {
                filter = item;
                updateFilter();
            }));
            tabs.add(tab);
            extra -= padding;
            x += w + 3;
        }
        updateTabs();
        int btn = Math.min(104, (inner - 12) / 3);
        refreshBtn = addRenderableWidget(new SettingsButton(left, height - 35, btn, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::loadEntries));
        retrySaveBtn = addRenderableWidget(new SettingsButton(left + btn + 6, height - 35, btn, 20,
                text("retry_save"), this::retrySave));
        addRenderableWidget(new SettingsButton(right - btn, height - 35, btn, 20,
                CommonComponents.GUI_BACK, this::onClose).primary());

        if (book != null && book == StructureFinder.exploration() && revision >= 0
                && language == Language.getInstance() && revision == book.revision()) {
            target = book.target();
            rebuild(anchor);
            updateSummaryStatus();
            updateRetryButton();
        } else {
            loadEntries();
        }
    }

    @Override protected int scrollbarX() {
        return split && index.size() > 0 ? listRight + 6 : super.scrollbarX();
    }

    @Override public void tick() {
        super.tick();
        if (book != StructureFinder.exploration()) loadEntries();
        refreshTarget();
        updateRetryButton();
    }

    private void refreshTarget() {
        var next = book == null ? null : book.target();
        if (target == next) return;
        target = next;
        for (EntryCard card : cards) card.updateTracking();
        if (details != null) details.updateTracking();
    }

    private void setStatus(Component message, int color) {
        status = message;
        statusColor = color;
        String full = message.getString();
        String line = fit(font, full, right - statusX);
        statusLine = visual(line);
        statusClipped = !line.equals(full);
    }

    private void updateRetryButton() {
        var state = BackendOperations.state(SAVE);
        boolean pending = book != null && book.canRetrySave();
        if (state != lastSaveState || pending != retrySaveBtn.visible) {
            lastSaveState = state;
            retrySaveBtn.visible = pending;
            if (pending) {
                retrySaveBtn.setMessage(text(state.retryable() ? "retry_save" : "save_now"));
                retrySaveBtn.setTooltip(Tooltip.create(text(state.retryable() ? "retry_save_hint" : "save_now_hint")));
            }
        }
        refreshBtn.active = !mutating && !loading;
        retrySaveBtn.active = pending && !state.loading() && !mutating && !loading;
        if (loading || mutating) return;
        boolean failed = pending && state.retryable();
        if (failed && !showingUnsavedBanner) {
            setStatus(text("unsaved_failed_banner", BackendOperationText.errorText(state.errorCode())), CONTROL_ERROR);
            showingUnsavedBanner = true;
        } else if (!failed && showingUnsavedBanner) {
            updateSummaryStatus();
        }
    }

    private static Component label(Filter value) {
        return text("filter_" + value.name().toLowerCase(Locale.ROOT));
    }

    private void updateTabs() {
        for (Filter f : FILTERS) tabs.get(f.ordinal()).setSelectedTab(filter == f);
    }

    private void updateFilter() {
        updateTabs();
        if (!index.filter(filter, query)) return;
        resetScroll();
        selected = -1;
        rebuild(null);
        if (!loading && !mutating && !showingUnsavedBanner && revision >= 0) updateSummaryStatus();
    }

    private static Map<String, String> displayNames() {
        var names = new HashMap<String, String>();
        for (var type : StructureFinderCatalog.entries()) names.put(type.id(), type.name().getString());
        return names;
    }

    private record Loaded(long revision, ExplorationIndex index) {}

    private void loadEntries() {
        int request = ++loadRequest;
        var current = StructureFinder.exploration();
        if (current != book) {
            book = current;
            mutating = false;
            selected = -1;
            revision = -1;
            target = current == null ? null : current.target();
            types.clear();
            resetScroll();
            index = new ExplorationIndex(List.of(), Map.of());
            rebuild(null);
        }
        showingUnsavedBanner = false;
        loading = book != null;
        updateActions();
        updateRetryButton();
        if (!loading) {
            setStatus(text("no_world"), SECONDARY);
            return;
        }
        setStatus(Component.translatable("config.spark_fix.operation.running"), ACCENT_INK);
        var names = displayNames();
        var locale = Language.getInstance();
        book.snapshot(true).thenApplyAsync(snapshot ->
                new Loaded(snapshot.revision(), new ExplorationIndex(snapshot.entries(), names)), Util.backgroundExecutor())
                .whenCompleteAsync((result, error) -> {
                    if (request != loadRequest || current != StructureFinder.exploration()) return;
                    loading = false;
                    if (error == null) {
                        language = locale;
                        revision = result.revision();
                        showEntries(result.index());
                    } else {
                        revision = -1;
                        index = new ExplorationIndex(List.of(), Map.of());
                        rebuild(null);
                        setStatus(text("load_failed", BackendOperationText.errorText(BackendOperations.errorCode(error))), CONTROL_ERROR);
                    }
                    updateRetryButton();
                }, minecraft);
    }

    private void showEntries(ExplorationIndex result) {
        Anchor anchor = anchor();
        index = result;
        index.filter(filter, query);
        rebuild(anchor);
        if (!mutating) updateSummaryStatus();
    }

    private void updateSummaryStatus() {
        showingUnsavedBanner = false;
        setStatus(filter == Filter.ALL && query.isBlank()
                ? text("summary", index.active, index.explored, index.favorites)
                : text("filtered_summary", index.size(), index.active, index.favorites), SECONDARY);
    }

    private void updateActions() {
        for (EntryCard card : cards) if (card.actions != null) card.actions.update();
        if (details != null) details.actions.update();
    }

    private void retrySave() { save(null, StructureExploration::retrySave); }

    private void save(Row row, Function<StructureExploration, CompletableFuture<?>> operation) {
        var current = book;
        if (mutating || current == null || current != StructureFinder.exploration()) return;
        long previous = revision;
        mutating = true;
        showingUnsavedBanner = false;
        setStatus(Component.translatable("config.spark_fix.operation.running"), ACCENT_INK);
        updateActions();
        updateRetryButton();
        operation.apply(current).whenCompleteAsync((result, error) -> {
            if (current != book) return;
            mutating = false;
            if (minecraft.gui.screen() != this || current != StructureFinder.exploration()) return;
            long latest = current.revision();
            Anchor anchor = anchor();
            if (error == null && result instanceof Entry entry && row != null && !loading
                    && previous == revision && latest == previous + 1 && index.replace(row, entry)) {
                revision = latest;
                rebuild(anchor);
                updateActions();
                updateSummaryStatus();
                updateRetryButton();
            } else if (error == null || current.canRetrySave() || latest != revision) {
                // Reconcile concurrent discoveries, merges and retained drafts against one queue snapshot.
                loadEntries();
            } else {
                updateActions();
                setStatus(text("save_failed", BackendOperationText.errorText(BackendOperations.errorCode(error))), CONTROL_ERROR);
                updateRetryButton();
            }
        }, minecraft);
    }

    private record Anchor(Row first, int position, int clipped, Row chosen) {}

    private Anchor anchor() {
        if (index.size() == 0) return null;
        int first = Math.min(index.size() - 1, firstVisible(offset));
        Row chosen = selected >= 0 && selected < index.size() ? index.get(selected) : null;
        return new Anchor(index.get(first), first, offset - rowTop(first), chosen);
    }

    private int rowTop(int i) { return split ? i * wheelStep : index.offset(i); }
    private int firstVisible(int scroll) {
        if (!split) return index.firstVisible(scroll);
        return scroll / wheelStep + (scroll % wheelStep < ROW_HEIGHT ? 0 : 1);
    }

    private void rebuild(Anchor anchor) {
        int next = anchor == null ? 0 : index.positionOf(anchor.chosen());
        if (next < 0) next = Math.max(0, selected);
        select(Math.min(next, index.size() - 1));
        layoutRows(split ? Math.max(0, (index.size() - 1) * wheelStep + ROW_HEIGHT) : index.height());
        if (anchor != null && index.size() > 0) {
            int first = index.positionOf(anchor.first());
            if (first < 0) first = Math.min(anchor.position(), index.size() - 1);
            int clipped = Math.clamp(anchor.clipped(), 0, split ? ROW_HEIGHT - 1 : index.get(first).height() - 1);
            restoreScroll(rowTop(first) + clipped);
        }
    }

    private void select(int position) {
        selected = position;
        Row row = selected >= 0 && split ? index.get(selected) : null;
        if (details != null && details.row == row) return;
        if (details != null) details.actions.remove();
        details = row == null ? null : new Details(row);
    }

    @Override protected void positionRows(int scroll) {
        offset = scroll;
        int first = firstVisible(scroll);
        int end = first;
        while (end < index.size() && rowTop(end) < scroll + viewportBottom - viewportTop) end++;

        // Retain overlapping rows on scroll. A successful edit changes at most one row object.
        while (!cards.isEmpty() && cards.getFirst().position < first) cards.removeFirst().remove();
        while (!cards.isEmpty() && cards.getLast().position >= end) cards.removeLast().remove();
        for (int i = first; i < end; i++) {
            int at = i - first;
            if (at < cards.size() && cards.get(at).position == i && cards.get(at).row != index.get(i)) {
                cards.remove(at).remove();
            }
            if (at == cards.size() || cards.get(at).position != i) cards.add(at, new EntryCard(i));
            cards.get(at).setTop(viewportTop + rowTop(i) - scroll);
        }
    }

    @Override public boolean keyPressed(KeyEvent event) {
        if (event.hasControlDown() && event.key() == GLFW.GLFW_KEY_F) {
            setFocused(searchBox);
            return true;
        }
        if (split && index.size() > 0 && (getFocused() == null || getFocused() == searchBox
                || getFocused() instanceof RowButton)) {
            int next = switch (event.key()) {
                case GLFW.GLFW_KEY_DOWN -> selected + 1;
                case GLFW.GLFW_KEY_UP -> selected - 1;
                case GLFW.GLFW_KEY_PAGE_DOWN -> selected + Math.max(1, (viewportBottom - viewportTop) / wheelStep);
                case GLFW.GLFW_KEY_PAGE_UP -> selected - Math.max(1, (viewportBottom - viewportTop) / wheelStep);
                default -> Integer.MIN_VALUE;
            };
            if (next != Integer.MIN_VALUE) {
                select(Math.clamp(next, 0, index.size() - 1));
                reveal(rowTop(selected), ROW_HEIGHT);
                if (getFocused() instanceof RowButton) focusSelected();
                return true;
            }
            if ((event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER)
                    && getFocused() == searchBox && details != null && !details.actions.buttons.isEmpty()) {
                setFocused(details.actions.buttons.getFirst());
                return true;
            }
        }
        boolean handled = super.keyPressed(event);
        if (handled && getFocused() instanceof RowButton row) {
            select(row.position);
            reveal(rowTop(selected), ROW_HEIGHT);
        }
        return handled;
    }

    private void focusSelected() {
        for (EntryCard card : cards) {
            if (card.position == selected) {
                setFocused(card.selector);
                return;
            }
        }
        setFocused(searchBox);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (!split && !inViewport(event.x(), event.y())) {
            var hit = getChildAt(event.x(), event.y()).orElse(null);
            for (EntryCard card : cards) if (card.actions.buttons.contains(hit)) return false;
        }
        return super.mouseClicked(event, doubled);
    }

    @Override public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        sheet(graphics, panelLeft, 10, panelWidth, height - 20);
        heading(graphics, font, heading, left, 21, Glyph.MAP);
        Glyph.SEARCH.draw(graphics, left, 41, searchBox.isFocused() ? ACCENT_INK : SECONDARY);
        if (showStatusLine()) graphics.text(font, statusLine, statusX, statusY, statusColor, false);
        if (details != null) details.render(graphics, mouseX, mouseY);
    }

    private boolean showStatusLine() {
        return index.size() > 0 || index.active > 0 || loading || showingUnsavedBanner;
    }

    @Override protected void extractRows(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        // The clipped list never intersects the fixed controls. Keep its overlap checks local.
        graphics.nextStratum();
        if (cards.isEmpty() && !loading) {
            boolean hint = !showStatusLine() && (book == null || statusColor == CONTROL_ERROR);
            Component message = hint ? status : text(filter == Filter.DELETED ? "empty_deleted" : "empty");
            empty.draw(graphics, font, Glyph.MAP, message, width / 2, viewportTop, viewportBottom,
                    right - left - 12, hint ? statusColor : SECONDARY);
        }
        for (EntryCard card : cards) card.render(graphics, mouseX, mouseY, delta);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (showStatusLine() && statusClipped && mouseX >= statusX && mouseX < right
                && mouseY >= statusY - 2 && mouseY < statusY + font.lineHeight + 3) {
            graphics.setTooltipForNextFrame(font, font.split(status, Math.min(panelWidth, 280)), mouseX, mouseY);
        }
    }

    @Override public void removed() {
        loadRequest++;
        loading = false;
    }

    @Override public void onClose() {
        var exploration = StructureFinder.exploration();
        var state = BackendOperations.state(SAVE);
        if (exploration != null && (exploration.canRetrySave() || state.loading() || mutating)) {
            minecraft.setScreenAndShow(new UnsavedLeaveScreen());
            return;
        }
        minecraft.setScreenAndShow(parent);
    }

    private final class SiteKind {
        final Component name;
        final FormattedCharSequence line;
        final int width;
        final ItemStack icon;
        final Glyph glyph;

        SiteKind(Row row) {
            name = Component.literal(row.name());
            line = name.getVisualOrderText();
            width = font.width(line);
            String type = row.entry().type();
            icon = minecraft.level == null ? null : StructureFinderFilter.icon(type).getDefaultInstance();
            glyph = StructureFinderFilter.symbol(type);
        }

        void draw(GuiGraphicsExtractor graphics, int x, int y) {
            if (icon == null) glyph.draw(graphics, x, y, ACCENT_INK);
            else graphics.fakeItem(icon, x, y);
        }
    }

    private final class Badge {
        final FormattedCharSequence line;
        final int width;
        Badge(String key) {
            line = text(key).getVisualOrderText();
            width = font.width(line);
        }
    }

    private static Component noteText(Entry entry) {
        if (entry.mergedInto() == null) {
            return entry.note().isBlank() ? text("no_note") : text("note_prefix", entry.note());
        }
        var message = Component.empty().append(text("merged_readonly"));
        if (!entry.note().isBlank()) message.append("\n").append(text("note_prefix", entry.note()));
        return message;
    }

    private void showFullText(GuiGraphicsExtractor graphics, Component content, int mouseX, int mouseY) {
        graphics.setTooltipForNextFrame(font, font.split(content, Math.min(300, panelWidth - 32)), mouseX, mouseY);
    }

    private final class RowButton extends Button {
        private int position;
        private HoverFade hover;

        RowButton() {
            super(left, 0, listRight - left, ROW_HEIGHT, Component.empty(), ignored -> {}, DEFAULT_NARRATION);
        }

        void bind(int position, Component label) {
            this.position = position;
            setMessage(label);
            visible = true;
            hover = null;
        }

        void recycle() {
            if (isFocused()) clearFocus();
            visible = false;
            spareSelectors.add(this);
        }

        @Override public void onPress(InputWithModifiers input) { select(position); }

        @Override public boolean isMouseOver(double x, double y) {
            return inViewport(x, y) && super.isMouseOver(x, y);
        }

        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
            boolean current = position == selected;
            if (hover == null && isHoveredOrFocused()) hover = new HoverFade();
            float amount = hover == null ? 0 : hover.sample(isHoveredOrFocused());
            int fill = current ? FINDER_ROW_SELECTED : blend(FINDER_ROW, FINDER_ROW_HOVER, amount);
            roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 6, fill);
            if (current) graphics.fill(getX(), getY() + 5, getX() + 2, getBottom() - 5, ACCENT);
        }
    }

    /** Text shared by the compact row, the detail pane and the mobile-size action card. */
    private final class SiteText {
        final SiteKind kind;
        final Entry entry;
        final int width;
        final FormattedCharSequence name;
        final String coords;
        final Badge badge;
        String discovered;
        Component fullLocation;
        FormattedCharSequence location;
        long distance = Long.MIN_VALUE;
        boolean tracked;

        SiteText(Row row, int width) {
            entry = row.entry();
            this.width = width;
            coords = entry.x() + ", " + entry.y() + ", " + entry.z();
            String key = entry.mergedInto() != null ? "badge_merged" : entry.deleted() ? "badge_deleted"
                    : entry.status() == Status.EXPLORED ? "status_explored" : "status_unexplored";
            badge = badges.computeIfAbsent(key, Badge::new);
            kind = types.computeIfAbsent(entry.type(), ignored -> new SiteKind(row));
            updateTracking();
            int room = width - badge.width - (entry.favorite() ? 49 : 28);
            name = kind.width <= room ? kind.line : visual(fit(font, row.name(), room));
        }

        String discovery() {
            if (discovered == null) {
                String count = text(entry.pieces().size() == 1 ? "meta_piece" : "meta_pieces", entry.pieces().size()).getString();
                discovered = TIME_FMT.format(Instant.ofEpochMilli(entry.firstSeen())) + "  ·  " + count;
            }
            return discovered;
        }

        void updateTracking() {
            tracked = target != null && target.id().equals(entry.id());
        }

        int badgeColor() {
            return entry.mergedInto() != null ? DISABLED : entry.deleted() ? CONTROL_ERROR
                    : entry.status() == Status.EXPLORED ? SUCCESS : SECONDARY;
        }

        void drawTitle(GuiGraphicsExtractor graphics, int x, int y, int iconY) {
            if (tracked) Glyph.COMPASS.draw(graphics, x, iconY, SUCCESS);
            else kind.draw(graphics, x, iconY);
            if (entry.favorite()) Glyph.STAR.draw(graphics, x + width - badge.width - 21, y - 3, WARNING);
            graphics.text(font, name, x + 20, y, TITLE, false);
            graphics.text(font, badge.line, x + width - badge.width, y, badgeColor(), false);
        }

        void coordinates(GuiGraphicsExtractor graphics, int x, int y, int available, boolean includeDetails,
                         int ink, int mouseX, int mouseY) {
            var player = minecraft.player;
            long meters = player == null ? -1 : Math.round(Math.hypot(
                    entry.x() + 0.5 - player.getX(), entry.z() + 0.5 - player.getZ()));
            if (meters != distance) {
                distance = meters;
                String suffix = meters < 0 ? "" : "  ·  " + (meters < 10_000 ? meters + " m" : Math.round(meters / 1000.0) + " km");
                if (includeDetails) suffix += "  ·  " + discovery();
                String full = coords + suffix;
                String fitted = fit(font, full, available);
                fullLocation = full.equals(fitted) ? null : Component.literal(full);
                location = visual(fitted);
            }
            graphics.text(font, location, x, y, ink, false);
            if (fullLocation != null && mouseX >= x && mouseX < x + available && mouseY >= y && mouseY < y + font.lineHeight) {
                showFullText(graphics, fullLocation, mouseX, mouseY);
            }
        }
    }

    private final class EntryCard {
        final int position;
        final Row row;
        final SiteText info;
        final RowButton selector;
        final Actions actions;
        final FormattedCharSequence note;
        final Component fullNote;
        int top;

        EntryCard(int position) {
            this.position = position;
            row = index.get(position);
            info = new SiteText(row, listRight - left - 18);
            if (split) {
                selector = spareSelectors.isEmpty() ? addWidget(new RowButton()) : spareSelectors.removeLast();
                selector.bind(position, info.kind.name);
                actions = null;
                note = null;
                fullNote = null;
                return;
            }
            selector = null;
            actions = new Actions(row, left + 8, listRight - left - 16, false);
            String summary = row.entry().note().isBlank() ? row.entry().mergedInto() == null ? ""
                    : text("merged_readonly").getString() : text("note_prefix", row.entry().note()).getString();
            String fitted = fit(font, summary, listRight - left - 18);
            note = summary.isEmpty() ? null : visual(fitted);
            fullNote = !summary.equals(fitted) || row.entry().mergedInto() != null ? noteText(row.entry()) : null;
        }

        void updateTracking() {
            info.updateTracking();
            if (actions != null) actions.updateTracking();
        }

        void setTop(int y) {
            top = y;
            if (split) selector.setY(y);
            else for (Button button : actions.buttons) {
                button.setY(y + row.height() - 26);
                button.visible = button.getY() < viewportBottom && button.getBottom() > viewportTop;
                if (!button.visible && button == getFocused()) clearFocus();
            }
        }

        void remove() {
            if (selector != null) selector.recycle();
            if (actions != null) actions.remove();
        }

        void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            if (split) {
                selector.extractRenderState(graphics, mouseX, mouseY, delta);
                info.drawTitle(graphics, left + 9, top + 4, top + 6);
                info.coordinates(graphics, left + 29, top + 16, info.width - 20, false, SECONDARY, mouseX, mouseY);
                return;
            }
            boolean hovered = mouseX >= left && mouseX < listRight && mouseY >= top && mouseY < top + row.height();
            roundedRect(graphics, left, top, listRight - left, row.height(), 7,
                    info.tracked ? FINDER_ROW_SELECTED : hovered ? FINDER_ROW_HOVER : FINDER_ROW);
            info.drawTitle(graphics, left + 9, top + 8, top + 4);
            info.coordinates(graphics, left + 9, top + 21, info.width, true, SECONDARY, mouseX, mouseY);
            if (note != null) graphics.text(font, note, left + 9, top + 33, MUTED, false);
            if (fullNote != null && hovered && inViewport(mouseX, mouseY) && mouseY >= top + 32 && mouseY < top + 43) {
                showFullText(graphics, fullNote, mouseX, mouseY);
            }
            for (Button button : actions.buttons) button.extractRenderState(graphics, mouseX, mouseY, delta);
        }
    }

    private final class Details {
        final Row row;
        final SiteText info;
        final Actions actions;
        final FormattedCharSequence discovered;
        final Component note;
        final List<FormattedCharSequence> lines;
        final int width = right - detailLeft;
        final int inner = width - 24;
        final boolean large = viewportBottom - viewportTop >= 208;
        final int coordinatesY = viewportTop + (large ? 62 : 32);
        final int textY = coordinatesY + 35;
        final int maxLines;

        Details(Row row) {
            this.row = row;
            info = new SiteText(row, inner);
            discovered = visual(fit(font, info.discovery(), inner));
            actions = new Actions(row, detailLeft + 12, inner, true);
            note = noteText(row.entry());
            lines = font.split(note, inner);
            int end = actions.buttons.isEmpty() ? viewportBottom - 9 : actions.buttons.getFirst().getY() - 6;
            maxLines = Math.max(1, (end - textY) / (font.lineHeight + 2));
        }

        void updateTracking() {
            info.updateTracking();
            actions.updateTracking();
        }

        void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
            int x = detailLeft + 12;
            roundedRect(graphics, detailLeft, viewportTop, width, viewportBottom - viewportTop, 8, FINDER_ROW);
            if (large) {
                roundedRect(graphics, x, viewportTop + 12, 40, 40, 6, ACCENT_SOFT);
                var pose = graphics.pose();
                pose.pushMatrix();
                pose.translate(x + 4, viewportTop + 16);
                pose.scale(2);
                info.kind.draw(graphics, 0, 0);
                pose.popMatrix();
                graphics.text(font, info.name, x + 50, viewportTop + 20, TITLE, false);
                graphics.text(font, info.badge.line, x + 50, viewportTop + 36, info.badgeColor(), false);
                if (row.entry().favorite()) Glyph.STAR.draw(graphics, right - 28, viewportTop + 17, WARNING);
                if (info.tracked) Glyph.COMPASS.draw(graphics, x + 54 + info.badge.width, viewportTop + 32, SUCCESS);
            } else info.drawTitle(graphics, x, viewportTop + 14, viewportTop + 10);
            info.coordinates(graphics, x, coordinatesY, inner, false, TITLE, mouseX, mouseY);
            graphics.text(font, discovered, x, coordinatesY + 14, SECONDARY, false);
            graphics.fill(x, coordinatesY + 27, right - 12, coordinatesY + 28, DIVIDER);
            int y = textY;
            for (int i = 0; i < Math.min(lines.size(), maxLines); i++) {
                graphics.text(font, lines.get(i), x, y, row.entry().note().isBlank() ? SECONDARY : MUTED, false);
                y += font.lineHeight + 2;
            }
            if (lines.size() > maxLines && mouseX >= x && mouseX < x + inner && mouseY >= textY && mouseY < y) {
                showFullText(graphics, note, mouseX, mouseY);
            }
        }
    }

    private final class Actions {
        final Row row;
        final boolean side;
        final List<Button> buttons = new ArrayList<>(5);
        Button delete, track;

        Actions(Row row, int x, int width, boolean side) {
            this.row = row;
            this.side = side;
            Entry entry = row.entry();
            if (entry.mergedInto() != null) return;
            if (entry.deleted()) {
                action(x, viewportBottom - 32, side ? width : 96, "restore",
                        () -> save(row, exp -> exp.restore(entry.id())));
            } else {
                int step = side ? (width + 6) / 2 : (width + 4) / 5;
                int w = step - (side ? 6 : 4);
                int first = viewportBottom - 84;
                boolean explored = entry.status() == Status.EXPLORED;
                track = action(x, first, side ? width : w, "track", () -> {
                    if (book == null || book != StructureFinder.exploration()) return;
                    book.toggleTarget(entry);
                    refreshTarget();
                });
                if (side) ((SettingsButton) track).primary();
                updateTracking();
                action(side ? x : x + step, first + 25, w, explored ? "mark_unexplored" : "mark_explored",
                        () -> save(row, exp -> exp.change(entry.id(), explored ? Status.UNEXPLORED : Status.EXPLORED, null, null)));
                action(side ? x + step : x + 2 * step, first + 25, side ? width - step : w,
                        entry.favorite() ? "unfavorite" : "favorite",
                        () -> save(row, exp -> exp.change(entry.id(), null, !entry.favorite(), null)));
                action(side ? x : x + 3 * step, first + 52, w, "edit_note",
                        () -> minecraft.setScreenAndShow(new NoteEditorScreen(row)));
                int deleteX = side ? x + step + 4 : x + 4 * step;
                delete = attach(new DeleteButton(deleteX, first + 52, x + width - deleteX,
                        () -> save(row, exp -> exp.deleteExplored(entry.id()))));
                delete.setTooltip(Tooltip.create(text(explored ? "delete_hint" : "delete_requires_explored")));
            }
            update();
        }

        private Button attach(Button button) {
            buttons.add(button);
            return side ? addRenderableWidget(button) : addWidget(button);
        }

        private Button action(int x, int y, int width, String key, Runnable run) {
            var title = text(key);
            boolean shorten = font.width(title) > width - (width < 68 ? 6 : 10);
            var button = new SettingsButton(x, y, width, 20, shorten ? text(key + "_short") : title, run);
            if (shorten) button.setTooltip(Tooltip.create(title));
            return attach(button);
        }

        void update() {
            for (var button : buttons) {
                button.active = !loading && !mutating && (button != delete || row.entry().status() == Status.EXPLORED)
                        && (button != track || book != null);
            }
        }

        void updateTracking() {
            if (track == null) return;
            boolean tracked = target != null && target.id().equals(row.entry().id());
            track.setMessage(text(tracked ? "untrack" : "track"));
            track.setTooltip(Tooltip.create(text(tracked ? "untrack_hint" : "track_hint")));
        }

        void remove() { for (var button : buttons) removeWidget(button); }
    }

    private final class DeleteButton extends Button {
        private final Caption caption = new Caption();

        DeleteButton(int x, int y, int width, Runnable action) {
            super(x, y, width, 20, text("delete"), ignored -> action.run(), DEFAULT_NARRATION);
        }

        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
            int color = active ? CONTROL_ERROR : DISABLED;
            int fill = active ? withAlpha(CONTROL_ERROR, isHoveredOrFocused() ? 0.25f : 0.10f) : CONTROL_DISABLED;
            roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 6, fill);
            int icon = getWidth() >= 74 ? 19 : 0;
            if (icon > 0) Glyph.TRASH.draw(graphics, getX() + 7, getY() + 2, color);
            caption.draw(graphics, font, getMessage(), getX() + icon, getY() + 6, getWidth() - icon, color, true);
        }
    }

    private final class NoteEditorScreen extends ThemedScreen {
        private final Row row;
        private final Entry entry;
        private final StructureExploration owner = book;
        private final String subtitle;
        private EditBox noteInput;
        private int boxLeft, boxTop, boxWidth, boxHeight;

        NoteEditorScreen(Row row) {
            super(text("note_title"));
            this.row = row;
            this.entry = row.entry();
            subtitle = row.name() + " (" + entry.x() + ", " + entry.y() + ", " + entry.z() + ")";
        }

        @Override
        protected void init() {
            boxWidth = Math.min(400, Math.max(200, width - 32));
            boxHeight = 114;
            boxLeft = (width - boxWidth) / 2;
            boxTop = (height - boxHeight) / 2;
            int left = boxLeft + 14;
            int innerW = boxWidth - 28;
            String draft = noteInput == null ? entry.note() : noteInput.getValue();
            noteInput = addRenderableWidget(new SettingsSearchBox(font, left, boxTop + 44, innerW, 20,
                    text("note_hint")));
            noteInput.setMaxLength(320);
            noteInput.setValue(draft);
            setInitialFocus(noteInput);
            int half = (innerW - 6) / 2;
            addRenderableWidget(new SettingsButton(left, boxTop + boxHeight - 30, half, 20,
                    Component.translatable("gui.spark_fix.collect_players.detail_save"), this::saveNote).primary());
            addRenderableWidget(new SettingsButton(left + half + 6, boxTop + boxHeight - 30, innerW - half - 6, 20,
                    CommonComponents.GUI_CANCEL, this::onClose));
        }

        private void saveNote() {
            String raw = noteInput.getValue();
            StringBuilder clean = new StringBuilder(raw.length());
            raw.codePoints().filter(cp -> !Character.isISOControl(cp)).forEach(clean::appendCodePoint);
            String note = clean.toString().strip();
            minecraft.setScreenAndShow(StructureExplorationScreen.this);
            if (owner == book && !note.equals(entry.note())) save(row, exp -> exp.change(entry.id(), null, null, note));
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (event.key() == GLFW.GLFW_KEY_ENTER || event.key() == GLFW.GLFW_KEY_KP_ENTER) {
                saveNote();
                return true;
            }
            return super.keyPressed(event);
        }

        @Override
        public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractBackground(graphics, mouseX, mouseY, delta);
            IntegrationSettingsStyle.sheet(graphics, boxLeft, boxTop, boxWidth, boxHeight);
            IntegrationSettingsStyle.title(graphics, font, title, boxLeft + 14, boxTop + 12, boxWidth - 28);
            graphics.text(font, IntegrationSettingsStyle.fit(font, subtitle, boxWidth - 28),
                    boxLeft + 14, boxTop + 28, IntegrationSettingsStyle.SECONDARY, false);
        }

        @Override
        public void onClose() {
            minecraft.setScreenAndShow(StructureExplorationScreen.this);
        }
    }

    private final class UnsavedLeaveScreen extends ThemedScreen {
        private int boxLeft, boxTop, boxWidth, boxHeight;
        private Button saveActionBtn;
        private BackendOperations.State previousSave;
        private boolean previousRetry, previousRunning;
        private List<FormattedCharSequence> bodyLines = List.of();
        private int bodyColor = IntegrationSettingsStyle.WARNING;

        UnsavedLeaveScreen() {
            super(text("unsaved_leave_title"));
        }

        @Override
        protected void init() {
            previousSave = null;
            boxWidth = Math.min(430, width - 32);
            int innerW = Math.max(1, boxWidth - 28);
            saveActionBtn = new SettingsButton(0, 0, 1, 20, text("retry_save"), this::retryFromModal);
            refreshState(innerW);
            int bodyHeight = Math.max((font.lineHeight + 2) * 5, bodyLines.size() * (font.lineHeight + 2));
            boxHeight = Math.min(height - 24, 34 + bodyHeight + 44);
            boxLeft = (width - boxWidth) / 2;
            boxTop = (height - boxHeight) / 2;

            int left = boxLeft + 14;
            int btnY = boxTop + boxHeight - 30;
            int gap = 6;
            int btnW = Math.max(1, (innerW - gap * 2) / 3);
            int lastW = Math.max(1, innerW - (btnW + gap) * 2);
            saveActionBtn.setRectangle(btnW, 20, left, btnY);
            addRenderableWidget(saveActionBtn);
            addRenderableWidget(new SettingsButton(left + btnW + gap, btnY, btnW, 20,
                    text("unsaved_leave_confirm"), () -> minecraft.setScreenAndShow(parent)));
            addRenderableWidget(new SettingsButton(left + (btnW + gap) * 2, btnY, lastW, 20,
                    CommonComponents.GUI_CANCEL, this::onClose));
        }

        @Override
        protected void repositionElements() {
            rebuildWidgets();
        }

        @Override
        public void tick() {
            super.tick();
            refreshState(Math.max(1, boxWidth - 28));
        }

        private void refreshState(int innerW) {
            StructureExploration exploration = StructureFinder.exploration();
            var saveState = BackendOperations.state(SAVE);
            boolean canRetry = exploration != null && exploration == book && exploration.canRetrySave();
            boolean running = saveState.loading() || mutating;
            if (previousSave == saveState && previousRetry == canRetry && previousRunning == running) return;
            previousSave = saveState;
            previousRetry = canRetry;
            previousRunning = running;
            boolean failedOrCancelled = saveState.retryable();
            Component body;
            if (running) {
                body = text("unsaved_leave_saving_body");
                bodyColor = IntegrationSettingsStyle.ACCENT_INK;
            } else if (canRetry && failedOrCancelled) {
                body = text("unsaved_leave_failed_body", BackendOperationText.errorText(saveState.errorCode()));
                bodyColor = IntegrationSettingsStyle.CONTROL_ERROR;
            } else if (canRetry) {
                body = text("unsaved_leave_pending_body");
                bodyColor = IntegrationSettingsStyle.WARNING;
            } else {
                body = text("save_ok");
                bodyColor = IntegrationSettingsStyle.SUCCESS;
            }
            bodyLines = font.split(body, innerW);
            saveActionBtn.setMessage(text(failedOrCancelled ? "retry_save" : "save_now"));
            saveActionBtn.active = canRetry && !running;
        }

        private void retryFromModal() {
            StructureExploration exploration = StructureFinder.exploration();
            if (exploration != book || !saveActionBtn.active) return;
            minecraft.setScreenAndShow(StructureExplorationScreen.this);
            retrySave();
        }

        @Override
        public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            super.extractBackground(graphics, mouseX, mouseY, delta);
            IntegrationSettingsStyle.sheet(graphics, boxLeft, boxTop, boxWidth, boxHeight);
            IntegrationSettingsStyle.title(graphics, font, title, boxLeft + 14, boxTop + 12, boxWidth - 28);
            int y = boxTop + 30;
            int maxY = boxTop + boxHeight - 36;
            for (FormattedCharSequence line : bodyLines) {
                if (y + font.lineHeight > maxY) break;
                graphics.text(font, line, boxLeft + 14, y, bodyColor, false);
                y += font.lineHeight + 2;
            }
        }

        @Override
        public void onClose() {
            minecraft.setScreenAndShow(StructureExplorationScreen.this);
        }
    }
}

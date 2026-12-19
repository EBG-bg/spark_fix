// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import dev.codex.spark_fix.ExplorationIndex.Filter;
import dev.codex.spark_fix.StructureExploration.Entry;
import dev.codex.spark_fix.StructureExploration.Status;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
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

/** Persistent per-world/dimension exploration checklist for Structure Finder detections. */
final class StructureExplorationScreen extends SettingsListScreen {
    private static final String PREFIX = "gui.spark_fix.structure_finder.exploration_";
    private static final int EXPLORATION_ROW = 0xA5365068;
    private static final int EXPLORATION_ROW_HOVER = 0xC64B6E88;
    private static final int EXPLORATION_ROW_SELECTED = 0xD25581A0;
    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .withZone(ZoneId.systemDefault());
    private static final String SAVE = "structure.exploration_save";
    private static final Filter[] FILTERS = Filter.values();
    private final Screen parent;
    private Filter filter = Filter.ALL;
    private String query = "";
    private StructureExploration book;
    private ExplorationIndex index = new ExplorationIndex(List.of(), Map.of());
    private final List<EntryCard> cards = new ArrayList<>();
    private Button filterBtn, retrySaveBtn;
    private EditBox searchBox;
    private Component status;
    private String statusLine;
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
        cards.clear();
        lastSaveState = null;
        panelWidth = Math.min(640, Math.max(240, width - 24));
        panelLeft = (width - panelWidth) / 2;
        int left = panelLeft + 14;
        int contentWidth = Math.max(1, panelWidth - 28);

        int filterWidth = 88;
        for (Filter value : FILTERS) filterWidth = Math.max(filterWidth, font.width(label(value)) + 18);
        filterWidth = Math.min(contentWidth / 2, filterWidth);
        int searchWidth = Math.max(1, contentWidth - filterWidth - 6);
        searchBox = addRenderableWidget(new SettingsSearchBox(font, left, 38, searchWidth, 20,
                text("search")));
        searchBox.setMaxLength(128);
        searchBox.setValue(query);
        searchBox.setResponder(value -> {
            query = value;
            resetScroll();
            rebuildCards();
        });
        filterBtn = addRenderableWidget(new SettingsButton(left + searchWidth + 6, 38, filterWidth, 20,
                label(filter), () -> cycleFilter(1)));
        filterBtn.setTooltip(Tooltip.create(text("filter_hint")));

        viewportTop = 80;
        viewportBottom = height - 43;
        int footerY = height - 35;
        int btnGap = 6;
        int btnWidth = Math.max(1, Math.min(116, (contentWidth - btnGap * 2) / 3));
        addRenderableWidget(new SettingsButton(left, footerY, btnWidth, 20,
                Component.translatable("gui.spark_fix.patch_monitor.refresh"), this::loadEntries));
        retrySaveBtn = addRenderableWidget(new SettingsButton(left + btnWidth + btnGap, footerY, btnWidth, 20,
                text("retry_save"), this::retrySave));
        addRenderableWidget(new SettingsButton(left + contentWidth - btnWidth, footerY, btnWidth, 20,
                CommonComponents.GUI_BACK, this::onClose).primary());

        loadEntries();
    }

    @Override
    public void tick() {
        super.tick();
        if (book != StructureFinder.exploration()) loadEntries();
        updateRetryButton();
    }

    private void setStatus(Component message, int color) {
        status = message;
        statusColor = color;
        statusLine = IntegrationSettingsStyle.fit(font, message.getString(), panelWidth - 28);
        statusClipped = font.width(message) > panelWidth - 28;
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
        retrySaveBtn.active = pending && !state.loading() && !mutating;
        if (loading || mutating) return;
        boolean failed = pending && state.retryable();
        if (failed && !showingUnsavedBanner) {
            setStatus(text("unsaved_failed_banner", BackendOperationText.errorText(state.errorCode())),
                    IntegrationSettingsStyle.CONTROL_ERROR);
            showingUnsavedBanner = true;
        } else if (!failed && showingUnsavedBanner) {
            updateSummaryStatus();
        }
    }

    private static Component label(Filter value) {
        return text("filter_" + value.name().toLowerCase(Locale.ROOT));
    }

    private void cycleFilter(int delta) {
        filter = FILTERS[Math.floorMod(filter.ordinal() + delta, FILTERS.length)];
        filterBtn.setMessage(label(filter));
        resetScroll();
        rebuildCards();
    }

    private static Map<String, String> displayNames() {
        var names = new HashMap<String, String>();
        for (var type : StructureFinderCatalog.entries()) names.put(type.id(), type.name().getString());
        return names;
    }

    private void loadEntries() {
        int request = ++loadRequest;
        var current = StructureFinder.exploration();
        if (current != book) {
            book = current;
            mutating = false;
            resetScroll();
            index = new ExplorationIndex(List.of(), Map.of());
        }
        showingUnsavedBanner = false;
        loading = book != null;
        rebuildCards();
        updateRetryButton();
        if (!loading) {
            setStatus(text("no_world"), IntegrationSettingsStyle.SECONDARY);
            return;
        }
        setStatus(Component.translatable("config.spark_fix.operation.running"), IntegrationSettingsStyle.ACCENT);
        var names = displayNames();
        book.entries(true).thenApplyAsync(entries -> new ExplorationIndex(entries, names), Util.backgroundExecutor())
                .whenCompleteAsync((result, error) -> {
                    if (request != loadRequest || current != StructureFinder.exploration()) return;
                    loading = false;
                    if (error == null) {
                        showEntries(result);
                    } else {
                        index = new ExplorationIndex(List.of(), Map.of());
                        rebuildCards();
                        setStatus(text("load_failed", BackendOperationText.errorText(BackendOperations.errorCode(error))),
                                IntegrationSettingsStyle.CONTROL_ERROR);
                    }
                    updateRetryButton();
                }, minecraft);
    }

    private void showEntries(ExplorationIndex result) {
        index = result;
        rebuildCards();
        if (!mutating) updateSummaryStatus();
    }

    private void updateSummaryStatus() {
        showingUnsavedBanner = false;
        setStatus(text("summary", index.active, index.explored, index.favorites), IntegrationSettingsStyle.SECONDARY);
    }

    private void retrySave() {
        save(StructureExploration::retrySave);
    }

    private void save(Function<StructureExploration, CompletableFuture<?>> operation) {
        var current = book;
        if (mutating || current == null || current != StructureFinder.exploration()) return;
        mutating = true;
        showingUnsavedBanner = false;
        setStatus(Component.translatable("config.spark_fix.operation.running"), IntegrationSettingsStyle.ACCENT);
        for (EntryCard card : cards) card.updateActions();
        updateRetryButton();
        operation.apply(current).whenCompleteAsync((ignored, error) -> {
            if (current != book) return;
            mutating = false;
            if (minecraft.gui.screen() != this || current != StructureFinder.exploration()) return;
            if (error == null || current.canRetrySave()) {
                // Failed writes retain a draft. Re-read it so subsequent edits build on the draft.
                loadEntries();
            } else {
                for (EntryCard card : cards) card.updateActions();
                setStatus(text("save_failed", BackendOperationText.errorText(BackendOperations.errorCode(error))),
                        IntegrationSettingsStyle.CONTROL_ERROR);
                updateRetryButton();
            }
        }, minecraft);
    }

    private void rebuildCards() {
        for (EntryCard card : cards) card.removeWidgets();
        cards.clear();
        index.filter(filter, query);
        layoutRows(index.height());
    }

    @Override protected void positionRows(int offset) {
        int first = index.firstVisible(offset);
        int end = first;
        while (end < index.size() && index.offset(end) < offset + viewportBottom - viewportTop) end++;

        // Retain focus and hover while a row stays in view, even during a long drag.
        while (!cards.isEmpty() && cards.getFirst().rowIndex < first) cards.removeFirst().removeWidgets();
        while (!cards.isEmpty() && cards.getLast().rowIndex >= end) cards.removeLast().removeWidgets();
        for (int i = first; i < end; i++) {
            int slot = i - first;
            if (slot == cards.size() || cards.get(slot).rowIndex != i) cards.add(slot, new EntryCard(i));
            cards.get(slot).setTop(viewportTop + index.offset(i) - offset);
        }
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_RIGHT
                && filterBtn.isMouseOver(event.x(), event.y())) {
            cycleFilter(-1);
            return true;
        }
        if (!inViewport(event.x(), event.y())) {
            var hit = getChildAt(event.x(), event.y()).orElse(null);
            for (EntryCard card : cards) if (card.buttons.contains(hit)) return false;
        }
        return super.mouseClicked(event, doubled);
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractBackground(graphics, mouseX, mouseY, delta);
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 10, panelWidth, height - 20);
        IntegrationSettingsStyle.heading(graphics, font, title, panelLeft + 14, 21, panelWidth - 28,
                IntegrationSettingsStyle.Glyph.MAP);
        if (showStatusLine()) graphics.text(font, statusLine, panelLeft + 14, 64, statusColor, false);
    }

    private boolean showStatusLine() {
        return index.size() > 0 || index.active > 0 || loading;
    }

    @Override protected void extractRows(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (cards.isEmpty() && !loading) {
            int mid = (viewportTop + viewportBottom) / 2;
            IntegrationSettingsStyle.structureIcon(graphics, width / 2 - 16, mid - 27);
            boolean hint = !showStatusLine() && (book == null || statusColor == IntegrationSettingsStyle.CONTROL_ERROR);
            Component empty = hint ? status : text(filter == Filter.DELETED ? "empty_deleted" : "empty");
            graphics.centeredText(font, IntegrationSettingsStyle.fit(font, empty.getString(), panelWidth - 36),
                    width / 2, mid + 12, hint ? statusColor : IntegrationSettingsStyle.SECONDARY);
        } else {
            for (EntryCard card : cards) card.render(graphics, mouseX, mouseY, delta);
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int statusWidth = panelWidth - 28;
        int statusY = showStatusLine() ? 64 : (viewportTop + viewportBottom) / 2 + 12;
        if (statusClipped
                && mouseX >= panelLeft + 14 && mouseX < panelLeft + 14 + statusWidth
                && mouseY >= statusY && mouseY < statusY + font.lineHeight) {
            graphics.setTooltipForNextFrame(font, font.split(status, Math.min(panelWidth, 280)), mouseX, mouseY);
        }
    }

    @Override
    public void removed() {
        loadRequest++;
        loading = false;
    }

    @Override
    public void onClose() {
        StructureExploration exploration = StructureFinder.exploration();
        var saveState = BackendOperations.state(SAVE);
        if (exploration != null && (exploration.canRetrySave() || saveState.loading() || mutating)) {
            minecraft.setScreenAndShow(new UnsavedLeaveScreen());
            return;
        }
        minecraft.setScreenAndShow(parent);
    }

    private final class EntryCard {
        private final int rowIndex;
        private final Entry entry;
        private final int x = panelLeft + 14;
        private final int width = panelWidth - 38;
        private final int height;
        private final int accent, badgeX;
        private final String heading, badge, coordinates, details, note;
        private final List<Button> buttons = new ArrayList<>(4);
        private Button delete;
        private int top;
        private long distance = Long.MIN_VALUE;
        private String meta;

        EntryCard(int rowIndex) {
            this.rowIndex = rowIndex;
            var row = index.get(rowIndex);
            entry = row.entry();
            height = row.height();
            boolean merged = entry.mergedInto() != null;
            boolean explored = entry.status() == Status.EXPLORED;
            accent = merged ? IntegrationSettingsStyle.DISABLED
                    : entry.deleted() ? IntegrationSettingsStyle.CONTROL_ERROR
                    : explored ? IntegrationSettingsStyle.SUCCESS
                    : StructureFinderHighlight.typeColor(entry.type()) | 0xFF000000;
            badge = text(merged ? "badge_merged" : entry.deleted() ? "badge_deleted"
                    : explored ? "status_explored" : "status_unexplored").getString();
            badgeX = x + width - 10 - font.width(badge);
            heading = IntegrationSettingsStyle.fit(font, row.name(), badgeX - x - (entry.favorite() ? 34 : 18));
            coordinates = entry.x() + ", " + entry.y() + ", " + entry.z();
            details = "  ·  " + text(entry.pieces().size() == 1 ? "meta_piece" : "meta_pieces", entry.pieces().size()).getString()
                    + "  ·  " + TIME_FMT.format(Instant.ofEpochMilli(entry.firstSeen()));
            String description = !entry.note().isBlank() ? text("note_prefix", entry.note()).getString()
                    : merged ? text("merged_readonly").getString() : "";
            note = IntegrationSettingsStyle.fit(font, description, width - 18);

            if (merged) return;
            if (entry.deleted()) {
                action(x + 8, 96, "restore", () -> save(exp -> exp.restore(entry.id())));
            } else {
                int step = (width - 12) / 4;
                int start = x + 8;
                action(start, step - 4, explored ? "mark_unexplored" : "mark_explored",
                        () -> save(exp -> exp.change(entry.id(), explored ? Status.UNEXPLORED : Status.EXPLORED, null, null)));
                action(start + step, step - 4, entry.favorite() ? "unfavorite" : "favorite",
                        () -> save(exp -> exp.change(entry.id(), null, !entry.favorite(), null)));
                action(start + step * 2, step - 4, "edit_note",
                        () -> minecraft.setScreenAndShow(new NoteEditorScreen(entry, row.name())));
                delete = action(start + step * 3, width - 16 - step * 3, "delete",
                        () -> save(exp -> exp.deleteExplored(entry.id())));
                delete.setTooltip(Tooltip.create(text(explored ? "delete_hint" : "delete_requires_explored")));
            }
            updateActions();
        }

        private Button action(int left, int width, String key, Runnable run) {
            var label = text(key);
            boolean shorten = font.width(label) > width - 6;
            Button button = addWidget(new SettingsButton(left, 0, width, 20, shorten ? text(key + "_short") : label, run));
            if (shorten) button.setTooltip(Tooltip.create(label));
            buttons.add(button);
            return button;
        }

        void updateActions() {
            for (Button button : buttons) {
                button.active = !mutating && (button != delete || entry.status() == Status.EXPLORED);
            }
        }

        void removeWidgets() {
            for (Button button : buttons) removeWidget(button);
        }

        void setTop(int y) {
            top = y;
            int buttonY = y + height - 26;
            for (Button button : buttons) {
                button.setY(buttonY);
                button.visible = buttonY < viewportBottom && button.getBottom() > viewportTop;
                if (!button.visible && button == getFocused()) clearFocus();
            }
        }

        private String metadata() {
            var player = minecraft.player;
            long meters = player == null ? -1 : Math.round(Math.hypot(
                    entry.x() + 0.5 - player.getX(), entry.z() + 0.5 - player.getZ()));
            if (meters != distance) {
                distance = meters;
                String suffix = meters < 0 ? "" : " · " + meters + "m";
                meta = IntegrationSettingsStyle.fit(font, coordinates + suffix + details, width - 18);
            }
            return meta;
        }

        void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            boolean hovered = mouseX >= x && mouseX < x + width && mouseY >= top && mouseY < top + height;
            int background = entry.favorite() && !entry.deleted() ? EXPLORATION_ROW_SELECTED
                    : hovered ? EXPLORATION_ROW_HOVER : EXPLORATION_ROW;
            IntegrationSettingsStyle.roundedRect(graphics, x, top, width, height, 7, background);
            int textX = x + 10;
            if (entry.favorite()) {
                IntegrationSettingsStyle.Glyph.STAR.draw(graphics, x + 7, top + 4, IntegrationSettingsStyle.WARNING);
                textX += 16;
            }
            graphics.text(font, heading, textX, top + 8, IntegrationSettingsStyle.TITLE, false);
            graphics.text(font, badge, badgeX, top + 8, accent, false);
            graphics.text(font, metadata(), x + 10, top + 21, IntegrationSettingsStyle.SECONDARY, false);
            if (!note.isEmpty()) graphics.text(font, note, x + 10, top + 33, IntegrationSettingsStyle.MUTED, false);
            for (Button button : buttons) button.extractRenderState(graphics, mouseX, mouseY, delta);
        }
    }

    private final class NoteEditorScreen extends Screen {
        private final Entry entry;
        private final StructureExploration owner = book;
        private final String subtitle;
        private EditBox noteInput;
        private int boxLeft, boxTop, boxWidth, boxHeight;

        NoteEditorScreen(Entry entry, String name) {
            super(text("note_title"));
            this.entry = entry;
            subtitle = name + " (" + entry.x() + ", " + entry.y() + ", " + entry.z() + ")";
        }

        @Override
        protected void init() {
            boxWidth = Math.min(400, Math.max(200, width - 32));
            boxHeight = 114;
            boxLeft = (width - boxWidth) / 2;
            boxTop = (height - boxHeight) / 2;
            int left = boxLeft + 14;
            int innerW = boxWidth - 28;
            noteInput = addRenderableWidget(new SettingsSearchBox(font, left, boxTop + 44, innerW, 20,
                    text("note_hint")));
            noteInput.setMaxLength(320);
            noteInput.setValue(entry.note());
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
            if (owner == book && !note.equals(entry.note())) save(exp -> exp.change(entry.id(), null, null, note));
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

    private final class UnsavedLeaveScreen extends Screen {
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
                bodyColor = IntegrationSettingsStyle.ACCENT;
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

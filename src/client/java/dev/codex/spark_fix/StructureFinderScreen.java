// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.InputWithModifiers;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.util.Util;
import net.minecraft.world.item.ItemStack;
import org.lwjgl.glfw.GLFW;

import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

import static dev.codex.spark_fix.IntegrationSettingsStyle.*;

/** Search and continuous selection controls, usable with or without owo-lib. */
public final class StructureFinderScreen extends SettingsListScreen {
    private static final String PREFIX = "gui.spark_fix.structure_finder.";
    private static final long EDIT_DELAY_NANOS = 200_000_000L;
    private static final int GAP = 4;
    private static final int HEADER_Y = 15;
    private static final int SEARCH_Y = 42;
    private static final int SIDE_WIDTH = 110;
    private static final Component SCOPE_TITLE = label("scope");
    private static final Component PRESET_TITLE = label("presets");

    private final Screen parent;
    private final List<FilterButton> filters = new ArrayList<>();
    private final List<TypeButton> catalogue = new ArrayList<>();
    private final List<TypeButton> rows = new ArrayList<>();
    private final EmptyState empty = new EmptyState();
    private StructureFinderFilter filter = StructureFinderFilter.ALL;
    private String query = "";
    private boolean advanced;

    private record Options(Set<String> types, int similarity, int workers) {}
    private Options applied = new Options(StructureFinder.selectedTypes(),
            SparkFixConfig.structureFinderSimilarity(), SparkFixConfig.structureFinderScanThreads());
    private Options draft = applied;
    private long submitAt;
    private boolean draggingSlider, saveFailed;
    private CompletableFuture<Boolean> saving;
    private Runnable afterSave;

    private int left, right, listLeft, listTop, columns, cellWidth, rowHeight, presetTop;
    private int chosenRight, chosenWidth, guideLeft, matchRight, matchWidth, statusWidth;
    private boolean sidebar, narrow, filtered, statusClipped;
    private FormattedCharSequence headingLine, chosen, matches, guide, budgetText, statusLine;
    private int typeCount, workerLimit, budgetMicros;
    private EditBox search;
    private Button switchGroup, clearSearch, select, deselect, options, performance;
    private Button pauseButton, rescanButton, explorationButton, logButton, retryButton;
    private OptionSlider similarity, workers;
    private boolean pauseShown;
    private Component status, controlNotice;
    private String lastFailure;
    private int statusColor;
    private double progress;
    private long noticeUntil;

    public StructureFinderScreen(Screen parent) {
        super(label("title"));
        this.parent = parent;
    }

    private static Component label(String key, Object... args) {
        return Component.translatable(PREFIX + key, args);
    }

    @Override
    protected void init() {
        // A resize replaces the slider before it can receive the release event.
        draggingSlider = false;
        panelWidth = Math.min(680, width - (width < 430 ? 12 : 24));
        panelLeft = (width - panelWidth) / 2;
        left = panelLeft + (width < 430 ? 12 : 16);
        right = width - left;
        narrow = right - left < 380;
        sidebar = right - left >= 500 && height >= 314;
        listLeft = left + (sidebar ? SIDE_WIDTH + 16 : 0);
        columns = right - listLeft >= 368 ? 2 : 1;
        cellWidth = (right - listLeft - (columns - 1) * 6) / columns;
        rowHeight = height < 286 ? 20 : 24;
        viewportBottom = height - 62;
        filters.clear();
        catalogue.clear();
        typeCount = 0;
        for (var entry : StructureFinderCatalog.entries()) if (entry.detectable()) typeCount++;

        int optionsWidth = Math.max(font.width(label("advanced")), font.width(label("collapse"))) + 14;
        int checklistWidth = font.width(label("exploration_open")) + 14;
        chosenRight = right - optionsWidth - checklistWidth - GAP - 10;
        int titleWidth = font.width(title) + 21;
        Component subtitle = label("subtitle");
        int reserve = font.width(label("chosen", typeCount, typeCount)) + 22;
        guideLeft = left + titleWidth + 12;
        guide = chosenRight - left - titleWidth - reserve >= font.width(subtitle) ? subtitle.getVisualOrderText() : null;
        explorationButton = button(right - checklistWidth, HEADER_Y, checklistWidth, "exploration_open",
                () -> leave(() -> minecraft.setScreenAndShow(new StructureExplorationScreen(this))));
        explorationButton.setTooltip(Tooltip.create(label("exploration_open_hint")));
        options = button(right - checklistWidth - GAP - optionsWidth, HEADER_Y, optionsWidth, "advanced", () -> {
            advanced = !advanced;
            layoutOptions();
        });
        options.setTooltip(Tooltip.create(label("advanced_hint")));

        initSearch();
        initFilters();
        int sliderWidth = (right - listLeft - 14) / 2;
        similarity = addRenderableWidget(new OptionSlider(listLeft, listTop, sliderWidth, false));
        workers = addRenderableWidget(new OptionSlider(right - sliderWidth, listTop, sliderWidth, true));
        int performanceWidth = font.width(label("performance")) + 12;
        performance = addRenderableWidget(new SettingsButton(right - performanceWidth, listTop + 23,
                performanceWidth, 18, label("performance"),
                () -> leave(() -> minecraft.setScreenAndShow(DiagnosticsScreen.performance(this)))));
        initFooter();
        for (var entry : StructureFinderCatalog.entries()) catalogue.add(addWidget(new TypeButton(entry)));
        lastFailure = null;
        budgetText = null;
        status = null;
        pauseShown = !StructureFinder.paused();
        rows.clear();
        layoutOptions();
        filterRows();
        refreshScanControls();
    }

    private SettingsButton button(int x, int y, int width, String key, Runnable action) {
        return addRenderableWidget(new SettingsButton(x, y, width, 20, label(key), action));
    }

    private void initSearch() {
        int selectWidth = Math.max(font.width(label("select_all")), font.width(label("select_matches"))) + 14;
        int deselectWidth = Math.max(font.width(label("deselect_all")), font.width(label("deselect_matches"))) + 14;
        if (narrow) {
            selectWidth = Math.max(36, font.width(label("select_short")) + 12);
            deselectWidth = Math.max(40, font.width(label("deselect_short")) + 12);
        }
        int selectX = right - deselectWidth - GAP - selectWidth;
        matchRight = selectX - 9;
        int searchRight = matchRight - font.width(label("matches", typeCount)) - 9;
        int searchX = listLeft + (narrow ? 0 : 21);
        int searchWidth = searchRight - searchX - 18;
        Component fullHint = label("search");
        Component hint = font.width(fullHint) <= searchWidth ? fullHint : label("search_short");
        search = addRenderableWidget(new SettingsSearchBox(font, searchX, SEARCH_Y, searchWidth, 20, hint, hint));
        search.setTooltip(Tooltip.create(fullHint));
        search.setMaxLength(128);
        search.setValue(query);
        search.setResponder(value -> {
            query = value;
            resetScroll();
            filterRows();
        });
        clearSearch = addRenderableWidget(new ClearSearchButton(searchRight - 18));
        select = button(selectX, SEARCH_Y, selectWidth, "select_all", () -> chooseMatches(true));
        deselect = button(right - deselectWidth, SEARCH_Y, deselectWidth, "deselect_all", () -> chooseMatches(false));
        select.setTooltip(Tooltip.create(label("select_matches_hint")));
        deselect.setTooltip(Tooltip.create(label("deselect_matches_hint")));
    }

    private void initFilters() {
        if (sidebar) {
            int sideStep = Math.clamp((viewportBottom - SEARCH_Y - 38) / 8, 21, 30);
            int y = SEARCH_Y + 17;
            for (var item : StructureFinderFilter.SCOPES) {
                filters.add(addRenderableWidget(new FilterButton(item, left, y, SIDE_WIDTH, sideStep - 2)));
                y += sideStep;
            }
            presetTop = y + 5;
            y = presetTop + 16;
            for (var item : StructureFinderFilter.PRESETS) {
                filters.add(addRenderableWidget(new FilterButton(item, left, y, SIDE_WIDTH, sideStep - 2)));
                y += sideStep;
            }
            listTop = SEARCH_Y + 32;
        } else {
            int switchWidth = Math.max(font.width(SCOPE_TITLE), font.width(PRESET_TITLE)) + 10;
            int y = SEARCH_Y + 25;
            for (var group : List.of(StructureFinderFilter.SCOPES, StructureFinderFilter.PRESETS)) {
                int free = right - left - switchWidth - group.size() * 2;
                for (var item : group) free -= font.width(label(item.key));
                int x = left;
                int remaining = group.size();
                for (var item : group) {
                    int pad = free / remaining--;
                    int w = font.width(label(item.key)) + pad;
                    filters.add(addRenderableWidget(new FilterButton(item, x, y, w, 20)));
                    free -= pad;
                    x += w + 2;
                }
            }
            switchGroup = button(right - switchWidth, y, switchWidth, "presets", () ->
                    changeFilter(filter.preset() ? StructureFinderFilter.ALL : StructureFinderFilter.STARTER));
            switchGroup.setTooltip(Tooltip.create(label("presets_hint")));
            listTop = y + 25;
        }
    }

    private void layoutOptions() {
        options.setMessage(label(advanced ? "collapse" : "advanced"));
        similarity.visible = workers.visible = performance.visible = advanced;
        viewportTop = listTop + (advanced ? 44 : 0);
        int available = height - 62 - viewportTop;
        int gap = height < 286 ? 2 : GAP;
        int slots = Math.max(1, (available + gap) / (rowHeight + gap));
        wheelStep = slots == 1 ? rowHeight + gap : Math.min(rowHeight + 6, (available - rowHeight) / (slots - 1));
        viewportBottom = viewportTop + (slots - 1) * wheelStep + rowHeight;
        layoutRows(contentHeight());
    }

    private int contentHeight() {
        return rows.isEmpty() ? 0 : (rows.getLast().index / columns) * wheelStep + rowHeight;
    }

    private void initFooter() {
        int y = height - 36;
        int doneWidth = Math.min(88, (right - left) / 5);
        int controls = right - left - doneWidth - 3 * GAP;
        int dismissWidth = narrow ? font.width(label("dismiss_short")) + 14 : controls / 3;
        int pauseWidth = (controls - dismissWidth) / 2;
        pauseButton = button(left, y, pauseWidth, "pause", () -> {
            submit(false);
            StructureFinder.setPaused(!StructureFinder.paused());
            controlNotice = null;
            refreshScanControls();
        });
        pauseButton.setTooltip(Tooltip.create(label("pause_hint")));
        rescanButton = button(left + pauseWidth + GAP, y, controls - dismissWidth - pauseWidth,
                narrow ? "rescan_short" : "rescan_nearby", () -> {
                    int queued = StructureFinder.rescanNearby();
                    controlNotice = label("rescan_queued", queued);
                    noticeUntil = System.nanoTime() + 3_000_000_000L;
                    refreshScanControls();
                });
        rescanButton.setTooltip(Tooltip.create(label("rescan_nearby_hint")));
        Button dismiss = button(right - doneWidth - GAP - dismissWidth, y, dismissWidth,
                narrow ? "dismiss_short" : "dismiss_all_highlights", StructureFinder::dismissAllHighlights);
        dismiss.setTooltip(Tooltip.create(label("dismiss_all_highlights_hint")));
        addRenderableWidget(new SettingsButton(right - doneWidth, y, doneWidth, 20,
                Component.translatable("config.spark_fix.done"), this::onClose).primary());
        int logWidth = font.width(label("open_log")) + 14;
        logButton = addRenderableWidget(new SettingsButton(right - logWidth, height - 59, logWidth, 18,
                label("open_log"), () -> Util.getPlatform().openPath(
                FabricLoader.getInstance().getGameDir().resolve("logs").resolve("latest.log"))));
        Component retry = Component.translatable("config.spark_fix.litematica_save_retry");
        retryButton = addRenderableWidget(new SettingsButton(left, height - 59, font.width(retry) + 14, 18,
                retry, () -> {
                    if (pauseSaveFailed()) StructureFinder.retryPauseSave();
                    submit(true);
                    refreshScanControls();
                }));
    }

    private void changeFilter(StructureFinderFilter next) {
        if (filter == next) return;
        filter = next;
        resetScroll();
        filterRows();
    }

    private void filterRows() {
        rows.clear();
        String needle = query.strip();
        if (needle.regionMatches(true, 0, "minecraft:", 0, 10)) needle = needle.substring(10);
        for (TypeButton row : catalogue) {
            row.visible = filter.includes(row.entry, draft.types) && row.entry.matches(needle);
            if (row.visible) {
                row.index = rows.size();
                row.setX(listLeft + row.index % columns * (cellWidth + 6));
                rows.add(row);
            }
        }
        if (!sidebar) {
            switchGroup.setMessage(filter.preset() ? SCOPE_TITLE : PRESET_TITLE);
            for (FilterButton tab : filters) tab.visible = tab.scope.preset() == filter.preset();
        }
        filtered = filter != StructureFinderFilter.ALL || !query.isBlank();
        clearSearch.visible = !query.isEmpty();
        select.setMessage(label(narrow ? "select_short" : filtered ? "select_matches" : "select_all"));
        deselect.setMessage(label(narrow ? "deselect_short" : filtered ? "deselect_matches" : "deselect_all"));
        matches = label("matches", rows.size()).getVisualOrderText();
        matchWidth = font.width(matches);
        layoutRows(contentHeight());
        refreshSelection();
    }

    private void refreshSelection() {
        int count = draft.types.size();
        chosen = label("chosen", count, typeCount).getVisualOrderText();
        if (font.width(chosen) + font.width(title) + 30 > chosenRight - left) chosen = visual(count + "/" + typeCount);
        chosenWidth = font.width(chosen);
        headingLine = visual(fit(font, title.getString(), chosenRight - chosenWidth - left - 29));
        boolean some = false, remaining = false;
        for (TypeButton row : rows) {
            if (!row.active) continue;
            if (draft.types.contains(row.entry.id())) some = true;
            else remaining = true;
        }
        select.active = remaining;
        deselect.active = some;
        for (FilterButton tab : filters) {
            if (tab.scope == StructureFinderFilter.SELECTED) tab.setCount(count);
        }
    }

    private void chooseMatches(boolean value) {
        Set<String> types = new LinkedHashSet<>(draft.types);
        // Only this filtered snapshot is affected, including when 'Selected' shrinks as items are cleared.
        for (TypeButton row : rows) {
            if (!row.active) continue;
            if (value) types.add(row.entry.id());
            else types.remove(row.entry.id());
        }
        selectTypes(types);
    }

    private void selectTypes(Set<String> types) {
        edit(new Options(Set.copyOf(types), draft.similarity, draft.workers));
        if (filter == StructureFinderFilter.SELECTED) filterRows();
        else refreshSelection();
    }

    private void edit(Options next) {
        if (draft.equals(next)) return;
        draft = next;
        submitAt = System.nanoTime() + EDIT_DELAY_NANOS;
        controlNotice = null;
        refreshScanControls();
    }

    @Override
    public void tick() {
        super.tick();
        if (!draggingSlider && !draft.equals(applied) && System.nanoTime() >= submitAt) submit(false);
        refreshScanControls();
    }

    /** Apply all three options as one operation. Each submitted snapshot has at most one save in flight. */
    private void submit(boolean retry) {
        if (!draft.equals(applied)) {
            StructureFinder.applyScanOptions(draft.types, draft.similarity, draft.workers);
            applied = draft;
        } else if (!retry || !saveFailed || saving != null) {
            return;
        }
        saveFailed = false;
        var request = SparkFixConfig.trySaveAsync();
        saving = request;
        request.whenCompleteAsync((saved, error) -> {
            if (saving != request) return;
            saving = null;
            saveFailed = error != null || !Boolean.TRUE.equals(saved);
            Runnable next = afterSave;
            afterSave = null;
            if (next != null && minecraft.gui.screen() == this) {
                if (!draft.equals(applied)) leave(next);
                else if (saveFailed) SettingsSaveFeedback.showFailure(this, () -> leave(next));
                else next.run();
            } else if (saveFailed) {
                SettingsSaveFeedback.notifyFailure();
            }
        }, minecraft);
    }

    private void leave(Runnable next) {
        if (afterSave != null) return;
        submit(true);
        if (saving != null) afterSave = next;
        else if (saveFailed) SettingsSaveFeedback.showFailure(this, () -> leave(next));
        else next.run();
    }

    @Override public void onClose() {
        leave(() -> minecraft.setScreenAndShow(parent));
    }

    @Override public void removed() {
        afterSave = null;
        draggingSlider = false;
        submit(false);
        super.removed();
    }

    private boolean pauseSaveFailed() {
        return BackendOperations.state("settings.structure_pause.save").retryable();
    }

    private void refreshScanControls() {
        if (pauseShown != StructureFinder.paused()) {
            pauseShown = StructureFinder.paused();
            pauseButton.setMessage(label((pauseShown ? "resume" : "pause") + (narrow ? "_short" : "")));
        }
        pauseButton.active = pauseShown || !draft.types.isEmpty();
        rescanButton.active = draft.equals(applied) && StructureFinder.canRescanNearby();
        explorationButton.active = StructureFinder.exploration() != null;
        String failure = StructureFinder.latestFailure();
        logButton.visible = failure != null;
        if (failure != null && !failure.equals(lastFailure)) {
            logButton.setTooltip(Tooltip.create(label("failure_details", failure)));
        }
        lastFailure = failure;
        retryButton.visible = saveFailed || pauseSaveFailed();
        if (retryButton.visible) retryButton.setX((logButton.visible ? logButton.getX() - GAP : right) - retryButton.getWidth());
        if (advanced) {
            int limit = StructureFinder.effectiveWorkerLimit();
            int micros = StructureFinder.clientBudgetMicros();
            if (budgetText == null || limit != workerLimit || micros != budgetMicros) {
                workerLimit = limit;
                budgetMicros = micros;
                String millis = BigDecimal.valueOf(micros, 3).stripTrailingZeros().toPlainString();
                budgetText = visual(fit(font, label("budget", limit, millis).getString(), performance.getX() - GAP - listLeft));
            }
        }
        refreshStatus();
    }

    private void refreshStatus() {
        var scan = StructureFinder.scanProgress();
        progress = scan.fraction();
        statusColor = MUTED;
        Component message;
        if (retryButton.visible) {
            message = Component.translatable("config.spark_fix.save_failed");
            statusColor = CONTROL_ERROR;
        } else if (afterSave != null) {
            message = label("saving");
        } else if (StructureFinder.templateError() != null) {
            message = label(StructureFinder.retryingTemplates() ? "templates_retrying" : "load_failed");
            statusColor = StructureFinder.retryingTemplates() ? WARNING : CONTROL_ERROR;
        } else if (draft.types.isEmpty()) {
            message = label("none_selected");
        } else if (!draft.equals(applied)) {
            message = label("pending");
        } else if (controlNotice != null && System.nanoTime() < noticeUntil) {
            message = controlNotice;
        } else if (minecraft.level == null) {
            message = label("no_world");
        } else if (StructureFinder.worldTypeCount() == 0) {
            message = label("no_active");
        } else if (pauseShown) {
            message = scan.total() == 0 ? label("paused_status")
                    : Component.translatable("hud.spark_fix.structure_finder.paused", scan.completed(), scan.total());
        } else if (minecraft.isPaused() && scan.total() == 0) {
            message = label("resume_game");
        } else if (StructureFinder.failedChunks() > 0) {
            message = label("scan_issues", scan.completed(), scan.total(),
                    StructureFinder.failedChunks(), StructureFinder.retryingChunks());
            statusColor = WARNING;
        } else {
            message = switch (scan.stage()) {
                case LOADING -> label("loading");
                case PREPARING -> Component.translatable("hud.spark_fix.structure_finder.preparing");
                case IDLE -> label("no_active");
                default -> label("status", StructureFinder.worldTypeCount(), StructureFinder.detections().size(),
                        scan.completed(), scan.total());
            };
        }
        int available = (retryButton.visible ? retryButton.getX() - GAP
                : logButton.visible ? logButton.getX() - GAP : right) - left;
        if (available != statusWidth || !message.equals(status)) {
            statusWidth = available;
            status = message;
            String text = status.getString();
            String fitted = fit(font, text, available);
            statusLine = visual(fitted);
            statusClipped = !fitted.equals(text);
        }
    }

    @Override protected void positionRows(int offset) {
        for (TypeButton row : rows) row.setY(viewportTop + row.index / columns * wheelStep - offset);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubled) {
        boolean handled = super.mouseClicked(event, doubled);
        if (getFocused() == clearSearch || getFocused() instanceof TypeButton row && !row.visible) setFocused(search);
        return handled;
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        boolean handled = super.mouseReleased(event);
        if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && draggingSlider) {
            draggingSlider = false;
            submit(false);
        }
        return handled;
    }

    @Override public boolean keyPressed(KeyEvent event) {
        boolean handled = super.keyPressed(event);
        if (handled && getFocused() instanceof TypeButton row) {
            if (!row.visible) setFocused(search);
            else reveal(row.index / columns * wheelStep, rowHeight);
        }
        return handled;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        sheet(graphics, panelLeft, 8, panelWidth, height - 16);
        heading(graphics, font, headingLine, left, HEADER_Y + 6, Glyph.COMPASS);
        if (guide != null) graphics.text(font, guide, guideLeft, HEADER_Y + 6, SECONDARY, false);
        graphics.text(font, chosen, chosenRight - chosenWidth, HEADER_Y + 6,
                draft.types.isEmpty() ? SECONDARY : SUCCESS, false);
        if (sidebar) {
            graphics.text(font, SCOPE_TITLE, left + 5, SEARCH_Y + 3, SECONDARY, false);
            graphics.text(font, PRESET_TITLE, left + 5, presetTop + 2, SECONDARY, false);
            graphics.fill(listLeft - 9, SEARCH_Y, listLeft - 8, height - 62, DIVIDER);
        }
        if (!narrow) Glyph.SEARCH.draw(graphics, listLeft, SEARCH_Y + 4, search.isFocused() ? ACCENT_INK : SECONDARY);
        graphics.text(font, matches, matchRight - matchWidth, SEARCH_Y + 6, filtered ? ACCENT_INK : SECONDARY, false);
        if (advanced && budgetText != null) {
            graphics.text(font, budgetText, listLeft, listTop + 28, SECONDARY, false);
        }
        if (rows.isEmpty()) {
            Component message = label(filter == StructureFinderFilter.SELECTED && draft.types.isEmpty()
                    ? "empty_selected" : "no_results");
            empty.draw(graphics, font, Glyph.SEARCH, message, (listLeft + right) / 2,
                    viewportTop, viewportBottom, right - listLeft, MUTED);
        }
        // Full-width footer stays below the sidebar even when the list snaps to fewer whole rows.
        int barY = height - 59;
        graphics.fill(left, barY, right, barY + 1, DIVIDER);
        if (progress > 0 && !draft.types.isEmpty()) {
            graphics.fill(left, barY - 1, left + (int) Math.round((right - left) * progress), barY + 1,
                    pauseShown ? WARNING : progress >= 1 ? SUCCESS : ACCENT);
        }
        graphics.text(font, statusLine, left, height - 53, statusColor, false);
        if (statusClipped && mouseX >= left && mouseX < left + statusWidth && mouseY >= height - 57 && mouseY < height - 40) {
            graphics.setTooltipForNextFrame(font, status, mouseX, mouseY);
        }
    }

    @Override protected void extractRows(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        for (TypeButton row : rows) {
            if (row.getBottom() > viewportTop && row.getY() < viewportBottom) {
                row.extractRenderState(graphics, mouseX, mouseY, partialTick);
            }
        }
    }

    private final class ClearSearchButton extends Button {
        ClearSearchButton(int x) {
            super(x, SEARCH_Y, 18, 20, label("clear_search"), ignored -> search.setValue(""), DEFAULT_NARRATION);
            setTooltip(Tooltip.create(getMessage()));
        }

        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
            graphics.centeredText(font, "×", getX() + 9, getY() + 6, isHoveredOrFocused() ? TITLE : SECONDARY);
        }
    }

    private final class FilterButton extends Button {
        private final StructureFinderFilter scope;
        private final HoverFade hover = new HoverFade();
        private final Caption caption = new Caption();
        private FormattedCharSequence count;
        private int countWidth;

        FilterButton(StructureFinderFilter scope, int x, int y, int width, int height) {
            super(x, y, width, height, label(scope.key), ignored -> changeFilter(scope), DEFAULT_NARRATION);
            this.scope = scope;
            setCount(StructureFinderCatalog.entries().stream()
                    .filter(entry -> scope.includes(entry, draft.types)).count());
            if (scope.preset()) setTooltip(Tooltip.create(label("presets_hint")));
            else if (scope != StructureFinderFilter.SELECTED) setTooltip(Tooltip.create(label("scope_hint")));
            setTooltipDelay(Duration.ofMillis(450));
        }

        private void setCount(long size) {
            count = visual(Long.toString(size));
            countWidth = font.width(count);
        }

        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float tick) {
            boolean current = filter == scope;
            float focus = hover.sample(isHoveredOrFocused());
            int x = getX(), y = getY(), w = getWidth(), h = getHeight();
            int ink = current || isHoveredOrFocused() ? TITLE : MUTED;
            if (current || focus > 0.01f) {
                roundedRect(graphics, x, y, w, h, 6, current ? FINDER_ROW_SELECTED : withAlpha(FINDER_ROW_HOVER, focus));
            }
            if (sidebar) {
                if (current) graphics.fill(x, y + 5, x + 2, y + h - 5, ACCENT);
                int tint = scope.glyph == Glyph.CHECK && light() ? ACCENT : current ? ACCENT_INK : SECONDARY;
                scope.glyph.draw(graphics, x + 6, y + (h - 16) / 2, tint);
                caption.draw(graphics, font, getMessage(), x + 28, y + h / 2 - 4, w - 52, ink, false);
                graphics.text(font, count, getRight() - 8 - countWidth, y + h / 2 - 4, SECONDARY, false);
            } else {
                if (current) graphics.fill(x + 5, y + h - 2, x + w - 5, y + h, ACCENT);
                caption.draw(graphics, font, getMessage(), x, y + h / 2 - 4, w, ink, true);
            }
        }
    }

    private final class TypeButton extends Button {
        private final StructureFinderCatalog.Entry entry;
        private final ItemStack icon;
        private final FormattedCharSequence name, dimension;
        private final int dimensionWidth;
        private final HoverFade hover = new HoverFade();
        private int index;

        private TypeButton(StructureFinderCatalog.Entry entry) {
            super(listLeft, viewportTop, cellWidth, rowHeight, entry.name(), ignored -> {}, DEFAULT_NARRATION);
            this.entry = entry;
            // The title screen can open this editor before item components have been bound.
            icon = minecraft.level == null ? null : StructureFinderFilter.icon(entry.id()).getDefaultInstance();
            String location = Component.translatableWithFallback(PREFIX + entry.dimension(), entry.dimension()).getString();
            String full = getMessage().getString();
            dimensionWidth = font.width(location);
            dimension = font.width(full) + dimensionWidth + 67 <= cellWidth ? visual(location) : null;
            name = visual(fit(font, full, cellWidth - 54));
            String id = entry.id().contains(":") ? entry.id() : "minecraft:" + entry.id();
            var tooltip = Component.literal(full.equals(entry.enName()) ? id : entry.enName() + " · " + id);
            if (entry.id().equals("buried_treasure")) tooltip.append("\n").append(label("treasure_hint"));
            setTooltip(Tooltip.create(tooltip));
            setTooltipDelay(Duration.ofMillis(400));
            active = entry.detectable();
        }

        @Override public void onPress(InputWithModifiers input) {
            Set<String> selected = new LinkedHashSet<>(draft.types);
            if (!selected.remove(entry.id())) selected.add(entry.id());
            selectTypes(selected);
        }

        @Override public boolean isMouseOver(double x, double y) {
            return inViewport(x, y) && super.isMouseOver(x, y);
        }

        private int dimensionColor() {
            return switch (entry.dimension()) {
                case "nether" -> light() ? 0xFF863D23 : 0xFFFFBDA3;
                case "end" -> light() ? 0xFF5C398E : 0xFFDDC6FF;
                case "overworld" -> light() ? 0xFF14594F : 0xFFA5DED2;
                default -> SECONDARY;
            };
        }

        @Override protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            boolean selected = draft.types.contains(entry.id());
            float focus = hover.sample(isHoveredOrFocused());
            int idle = selected ? FINDER_ROW_SELECTED : FINDER_ROW;
            roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 6, blend(idle, FINDER_ROW_HOVER, focus));
            int center = getY() + rowHeight / 2;
            if (icon != null) graphics.fakeItem(icon, getX() + 6, center - 8);
            else StructureFinderFilter.symbol(entry.id()).draw(graphics, getX() + 6, center - 8, dimensionColor());
            graphics.text(font, name, getX() + 28, center - 4, active ? TITLE : DISABLED, false);
            if (dimension != null) graphics.text(font, dimension, getRight() - dimensionWidth - 30,
                    center - 4, dimensionColor(), false);
            (selected ? Glyph.CHECK : Glyph.BOX).draw(graphics, getRight() - 22, center - 8,
                    selected ? light() ? ACCENT : ACCENT_INK : isHoveredOrFocused() ? TITLE : DISABLED);
        }
    }

    private final class OptionSlider extends SettingsSlider {
        private final boolean threads;
        private final int min, max;

        OptionSlider(int x, int y, int width, boolean threads) {
            super(x, y, width, 22, 0);
            this.threads = threads;
            min = threads ? 1 : 50;
            max = threads ? SparkFixConfig.structureFinderMaxScanThreads() : 100;
            value = normalized(threads ? draft.workers : draft.similarity);
            active = max > min;
            setTooltip(Tooltip.create(label(threads ? "scan_threads_hint" : "similarity_hint")));
            updateMessage();
        }

        private double normalized(int number) {
            return max == min ? 0 : (number - min) / (double) (max - min);
        }

        private int number() {
            return min + (int) Math.round(value * (max - min));
        }

        @Override protected void updateMessage() {
            setMessage(label(threads ? "scan_threads" : getWidth() < 150 ? "match_short" : "similarity", number()));
        }

        @Override protected void applyValue() {
            int next = number();
            value = normalized(next);
            edit(threads ? new Options(draft.types, draft.similarity, next)
                    : new Options(draft.types, next, draft.workers));
        }

        @Override public void onClick(MouseButtonEvent event, boolean doubled) {
            draggingSlider = true;
            super.onClick(event, doubled);
        }

        @Override public boolean keyPressed(KeyEvent event) {
            if (active && isFocused() && (event.isLeft() || event.isRight())) {
                setValue(normalized(Math.clamp(number() + (event.isRight() ? 1 : -1), min, max)));
                return true;
            }
            return super.keyPressed(event);
        }

        @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) { return false; }
    }
}

// SPDX-License-Identifier: MIT
// SPDX-FileCopyrightText: 2026 DianBing

package dev.codex.spark_fix;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Util;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Search and continuous selection controls, usable with or without owo-lib. */
public final class StructureFinderScreen extends SettingsListScreen {
    private static final int FINDER_ROW = 0xA5365068;
    private static final int FINDER_ROW_HOVER = 0xC64B6E88;
    private static final int FINDER_ROW_SELECTED = 0xD25581A0;
    private int rowHeight;
    private static final String PREFIX = "gui.spark_fix.structure_finder.";
    private int columns;
    private int cellWidth;
    private boolean compact;
    private boolean narrowFooter;
    private String guide;
    private String chosen;
    private int chosenWidth;
    private int chosenCount;
    private int typeCount;
    private Set<String> selectedTypes = Set.of();
    private Component status;
    private String statusLine;
    private boolean statusClipped;
    private int statusColor;
    private boolean pauseShown;
    private final Screen parent;
    private final List<TypeButton> rows = new ArrayList<>();
    private EditBox search;
    private String query = "";
    private Button pauseButton;
    private Button rescanButton;
    private Button explorationButton;
    private Component controlNotice;
    private long noticeUntil;
    private Button logButton;
    private String lastFailure;

    public StructureFinderScreen(Screen parent) {
        super(Component.translatable("gui.spark_fix.structure_finder.title"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        panelWidth = Math.min(640, Math.max(1, width - 24));
        panelLeft = (width - panelWidth) / 2;
        int contentLeft = panelLeft + 16;
        int contentRight = panelLeft + panelWidth - 16;
        int contentWidth = Math.max(1, contentRight - contentLeft);
        compact = height < 286;
        wheelStep = compact ? 26 : 28;
        rowHeight = compact ? 22 : 24;
        lastFailure = null;
        columns = contentWidth >= 408 ? 2 : 1;
        cellWidth = Math.max(1, (contentWidth - 8 - (columns - 1) * 6) / columns);
        guide = IntegrationSettingsStyle.fit(font, Component.translatable(PREFIX + "subtitle").getString(), contentWidth);
        chosen = null;
        typeCount = (int) StructureFinderCatalog.entries().stream().filter(StructureFinderCatalog.Entry::detectable).count();
        int gap = 4;
        String[] actions = {"select_all", "deselect_all", "dismiss_all_highlights", "exploration_open"};
        String[] shortKeys = {"select_short", "deselect_short", "dismiss_short", "exploration_open"};
        Component[] labels = new Component[actions.length];
        int[] widths = new int[actions.length];
        int total = 0;
        for (int pass = 0; pass < 2; pass++) {
            total = gap * (actions.length - 1);
            for (int i = 0; i < actions.length; i++) {
                labels[i] = Component.translatable(PREFIX + (pass == 0 ? actions[i] : shortKeys[i]));
                widths[i] = Math.max(40, font.width(labels[i]) + 16);
                total += widths[i];
            }
            if (total <= contentWidth) break;
        }
        boolean inline = contentWidth - total >= 180;
        int searchY = compact ? 32 : 49;
        int searchWidth = inline ? contentWidth - total - 10 : contentWidth;
        Component searchLabel = Component.translatable(PREFIX + "search");
        Component hint = font.width(searchLabel) <= searchWidth ? searchLabel : Component.translatable(PREFIX + "search_short");
        search = addRenderableWidget(new SettingsSearchBox(font, contentLeft, searchY, searchWidth, 20, hint, hint));
        search.setTooltip(Tooltip.create(searchLabel));
        search.setMaxLength(128);
        search.setValue(query);
        search.setResponder(value -> {
            query = value;
            resetScroll();
            rebuildRows();
        });
        int actionY = inline ? searchY : searchY + 24;
        int actionX = inline ? contentRight - total : contentLeft;
        int spare = inline ? 0 : contentWidth - total;
        for (int i = 0; i < actions.length; i++) {
            int extra = spare / (actions.length - i);
            int buttonWidth = Math.max(1, widths[i] + extra);
            spare -= extra;
            final int action = i;
            SettingsButton button = new SettingsButton(actionX, actionY, buttonWidth, 20, labels[i], () -> {
                switch (action) {
                    case 0 -> selectAllTypes();
                    case 1 -> clearAllTypes();
                    case 2 -> StructureFinder.dismissAllHighlights();
                    case 3 -> minecraft.setScreenAndShow(new StructureExplorationScreen(this));
                }
            });
            if (i == 3) explorationButton = button;
            button.setTooltip(Tooltip.create(Component.translatable(PREFIX + actions[i] + (i < 2 ? "" : "_hint"))));
            addRenderableWidget(button);
            actionX += buttonWidth + gap;
        }
        int sliderY = actionY + (compact ? 23 : 28);
        int workerWidth = Math.min(contentWidth / 2, Math.max(110, contentWidth / 3));
        addRenderableWidget(new SimilaritySlider(contentLeft, sliderY, contentWidth - workerWidth - 14));
        addRenderableWidget(new ScanWorkersSlider(contentRight - workerWidth, sliderY, workerWidth));
        viewportTop = sliderY + (compact ? 26 : 29);
        viewportBottom = height - 62;
        int footerGap = 5;
        int doneWidth = Math.max(1, Math.min(90, (contentWidth - footerGap * 2) / 3));
        int controlWidth = Math.max(1, (contentWidth - doneWidth - footerGap * 2) / 2);
        narrowFooter = controlWidth < 100;
        pauseButton = addRenderableWidget(new SettingsButton(contentLeft, height - 36, controlWidth, 22, Component.empty(), () -> {
                    StructureFinder.setPaused(!StructureFinder.paused());
                    refreshScanControls();
                }));
        pauseButton.setTooltip(Tooltip.create(Component.translatable(
                "gui.spark_fix.structure_finder.pause_hint")));
        rescanButton = addRenderableWidget(new SettingsButton(contentLeft + controlWidth + footerGap, height - 36, controlWidth, 22,
                Component.translatable(PREFIX + (narrowFooter ? "rescan_short" : "rescan_nearby")), () -> {
                    int queued = StructureFinder.rescanNearby();
                    controlNotice = Component.translatable("gui.spark_fix.structure_finder.rescan_queued", queued);
                    noticeUntil = System.nanoTime() + 3_000_000_000L;
                    refreshScanControls();
                }));
        rescanButton.setTooltip(Tooltip.create(Component.translatable(
                "gui.spark_fix.structure_finder.rescan_nearby_hint")));
        logButton = addRenderableWidget(new SettingsButton(contentRight - 90, height - 60, 90, 18,
                Component.translatable("gui.spark_fix.structure_finder.open_log"), () -> Util.getPlatform().openPath(
                FabricLoader.getInstance().getGameDir().resolve("logs").resolve("latest.log"))));
        addRenderableWidget(new SettingsButton(contentLeft + 2 * (controlWidth + footerGap), height - 36, doneWidth, 22,
                Component.translatable("config.spark_fix.done"), this::onClose).primary());
        rebuildRows();
        refreshScanControls();
    }

    private void refreshScanControls() {
        selectedTypes = StructureFinder.selectedTypes();
        if (chosen == null || pauseShown != StructureFinder.paused()) {
            pauseShown = StructureFinder.paused();
            pauseButton.setMessage(Component.translatable(PREFIX + (pauseShown ? "resume" : "pause")
                    + (narrowFooter ? "_short" : "")));
        }
        if (chosen == null || chosenCount != selectedTypes.size()) {
            chosenCount = selectedTypes.size();
            chosen = Component.translatable(PREFIX + "chosen", chosenCount, typeCount).getString();
            chosenWidth = font.width(chosen);
        }
        pauseButton.active = pauseShown || !selectedTypes.isEmpty();
        rescanButton.active = StructureFinder.canRescanNearby();
        explorationButton.active = StructureFinder.exploration() != null;
        String failure = StructureFinder.latestFailure();
        logButton.visible = failure != null;
        if (failure != null && !failure.equals(lastFailure)) {
            logButton.setTooltip(Tooltip.create(Component.translatable(PREFIX + "failure_details", failure)));
        }
        lastFailure = failure;
        refreshStatus();
    }

    @Override
    public void tick() {
        super.tick();
        refreshScanControls();
    }

    private void selectAllTypes() {
        Set<String> all = new LinkedHashSet<>();
        for (StructureFinderCatalog.Entry entry : StructureFinderCatalog.entries()) {
            if (entry.detectable()) all.add(entry.id());
        }
        StructureFinder.setSelectedTypes(all);
        refreshScanControls();
        SettingsSaveFeedback.saveNow();
    }

    private void clearAllTypes() {
        StructureFinder.setSelectedTypes(Set.of());
        refreshScanControls();
        SettingsSaveFeedback.saveNow();
    }

    private void rebuildRows() {
        if (getFocused() instanceof TypeButton) setFocused(search);
        for (TypeButton row : rows) removeWidget(row);
        rows.clear();
        int index = 0;
        for (StructureFinderCatalog.Entry entry : StructureFinderCatalog.entries()) {
            if (!entry.matches(query)) continue;
            TypeButton row = new TypeButton(entry, index++);
            rows.add(row);
            addWidget(row);
        }
        layoutRows(Math.ceilDiv(rows.size(), columns) * wheelStep - 4);
    }

    @Override protected void positionRows(int offset) {
        for (TypeButton row : rows) row.setY(viewportTop + row.index / columns * wheelStep - offset);
    }

    @Override public boolean keyPressed(KeyEvent event) {
        boolean handled = super.keyPressed(event);
        if (handled && getFocused() instanceof TypeButton row) reveal(row.index / columns * wheelStep, rowHeight);
        return handled;
    }

    @Override
    public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        super.extractBackground(graphics, mouseX, mouseY, partialTick);
        IntegrationSettingsStyle.sheet(graphics, panelLeft, 8, panelWidth, height - 16);
        IntegrationSettingsStyle.heading(graphics, font, title, panelLeft + 16, 18,
                panelWidth - 46 - chosenWidth, IntegrationSettingsStyle.Glyph.COMPASS);
        graphics.text(font, chosen, panelLeft + panelWidth - 16 - chosenWidth, 18,
                chosenCount > 0 ? IntegrationSettingsStyle.SUCCESS : IntegrationSettingsStyle.SECONDARY, false);
        if (!compact) graphics.text(font, guide, panelLeft + 16, 34, IntegrationSettingsStyle.SECONDARY, false);
        if (rows.isEmpty()) {
            int center = (viewportTop + viewportBottom) / 2;
            boolean room = viewportBottom - viewportTop >= 54;
            if (room) IntegrationSettingsStyle.Glyph.SEARCH.draw(graphics, width / 2 - 8, center - 17, IntegrationSettingsStyle.ACCENT);
            graphics.centeredText(font, Component.translatable(PREFIX + "no_results"),
                    width / 2, center + (room ? 7 : -4), IntegrationSettingsStyle.MUTED);
        }
        graphics.fill(panelLeft + 16, height - 61, panelLeft + panelWidth - 16, height - 60, IntegrationSettingsStyle.DIVIDER);
        graphics.text(font, statusLine, panelLeft + 16, height - 53, statusColor, false);
        if (statusClipped && mouseX >= panelLeft + 16 && mouseX < panelLeft + panelWidth - 16 - (logButton.visible ? 96 : 0)
                && mouseY >= height - 57 && mouseY < height - 40) {
            graphics.setTooltipForNextFrame(font, status, mouseX, mouseY);
        }
    }

    private void refreshStatus() {
        statusColor = IntegrationSettingsStyle.MUTED;
        if (StructureFinder.templateError() != null && !StructureFinder.templateError().isBlank()) {
            status = Component.translatable(StructureFinder.retryingTemplates()
                    ? "gui.spark_fix.structure_finder.templates_retrying"
                    : "gui.spark_fix.structure_finder.load_failed");
            statusColor = StructureFinder.retryingTemplates() ? 0xFFFFD782 : 0xFFFF9292;
        } else if (StructureFinder.templatesLoading()) {
            status = Component.translatable("gui.spark_fix.structure_finder.loading");
        } else if (selectedTypes.isEmpty()) {
            status = Component.translatable("gui.spark_fix.structure_finder.none_selected");
        } else if (controlNotice != null && System.nanoTime() < noticeUntil) {
            status = controlNotice;
        } else if (StructureFinder.paused()) {
            status = Component.translatable("gui.spark_fix.structure_finder.paused_status");
        } else if (StructureFinder.failedChunks() > 0) {
            status = Component.translatable("gui.spark_fix.structure_finder.scan_issues",
                    StructureFinder.scannedChunks(), StructureFinder.scanTotalChunks(),
                    StructureFinder.failedChunks(), StructureFinder.retryingChunks());
            statusColor = 0xFFFFD782;
        } else {
            status = Component.translatable("gui.spark_fix.structure_finder.status",
                    selectedTypes.size(), StructureFinder.detections().size(),
                    StructureFinder.scannedChunks(), StructureFinder.scanTotalChunks());
        }
        int statusWidth = Math.max(1, panelWidth - 32 - (logButton.visible ? 96 : 0));
        String text = status.getString();
        statusLine = IntegrationSettingsStyle.fit(font, text, statusWidth);
        statusClipped = !statusLine.equals(text);
    }

    @Override protected void extractRows(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        for (TypeButton row : rows) {
            if (row.getBottom() > viewportTop && row.getY() < viewportBottom) {
                row.extractRenderState(graphics, mouseX, mouseY, partialTick);
            }
        }
    }

    @Override
    public void onClose() {
        if (SparkFixConfig.trySave()) minecraft.setScreenAndShow(parent);
        else SettingsSaveFeedback.showFailure(this, this::onClose);
    }

    private final class TypeButton extends Button {
        private final StructureFinderCatalog.Entry entry;
        private final int index;
        private final String label;
        private final String dimension;
        private final int dimensionWidth;
        private final int dimensionColor;
        private final IntegrationSettingsStyle.HoverFade hoverFade = new IntegrationSettingsStyle.HoverFade();

        private TypeButton(StructureFinderCatalog.Entry entry, int index) {
            super(panelLeft + 16 + index % columns * (cellWidth + 6), viewportTop, cellWidth, rowHeight,
                    entry.name(), ignored -> {}, DEFAULT_NARRATION);
            this.entry = entry;
            this.index = index;
            String location = Component.translatable(PREFIX + entry.dimension()).getString();
            int width = font.width(location);
            String full = getMessage().getString();
            dimension = font.width(full) + width + 53 <= getWidth() ? location : "";
            dimensionWidth = dimension.isEmpty() ? 0 : width;
            dimensionColor = switch (entry.dimension()) {
                case "nether" -> 0xFFF7AC91;
                case "end" -> 0xFFD0B7FF;
                case "overworld" -> 0xFF8CCDBE;
                default -> IntegrationSettingsStyle.SECONDARY;
            };
            label = IntegrationSettingsStyle.fit(font, full, getWidth() - 36);
            Component tooltip = entry.id().equals("buried_treasure")
                    ? Component.translatable("gui.spark_fix.structure_finder.treasure_hint")
                    : Component.literal(entry.enName() + " · " + entry.id());
            setTooltip(Tooltip.create(tooltip));
            active = entry.detectable();
        }

        @Override
        public void onPress(net.minecraft.client.input.InputWithModifiers input) {
            Set<String> selected = new LinkedHashSet<>(StructureFinder.selectedTypes());
            if (!selected.remove(entry.id())) selected.add(entry.id());
            StructureFinder.setSelectedTypes(selected);
            refreshScanControls();
            SettingsSaveFeedback.saveNow();
        }

        @Override
        public boolean isMouseOver(double x, double y) { return inViewport(x, y) && super.isMouseOver(x, y); }

        @Override
        protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
            boolean selected = selectedTypes.contains(entry.id());
            float hover = hoverFade.sample(isHoveredOrFocused());
            int idleColor = selected ? FINDER_ROW_SELECTED : FINDER_ROW;
            IntegrationSettingsStyle.roundedRect(graphics, getX(), getY(), getWidth(), getHeight(), 6,
                    IntegrationSettingsStyle.blend(idleColor, selected ? 0xD86591AE : FINDER_ROW_HOVER, hover));
            var glyph = selected ? IntegrationSettingsStyle.Glyph.CHECK : IntegrationSettingsStyle.Glyph.BOX;
            int center = getY() + rowHeight / 2;
            glyph.draw(graphics, getX() + 6, center - 8, selected ? IntegrationSettingsStyle.ACCENT
                    : isHoveredOrFocused() ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.DISABLED);
            graphics.text(font, label, getX() + 28, center - 4,
                    active ? IntegrationSettingsStyle.TITLE : IntegrationSettingsStyle.DISABLED, false);
            if (!dimension.isEmpty()) graphics.text(font, dimension, getRight() - dimensionWidth - 9,
                    center - 4, dimensionColor, false);
        }
    }

    private static final class SimilaritySlider extends SettingsSlider {
        private boolean dirty;
        private SimilaritySlider(int x, int y, int width) {
            super(x, y, Math.max(1, width), 22, (SparkFixConfig.structureFinderSimilarity() - 50) / 50.0);
            setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.structure_finder.similarity_hint")));
            updateMessage();
        }

        private int percentage() { return Math.clamp(50 + (int) Math.round(value * 50), 50, 100); }

        @Override protected void updateMessage() {
            setMessage(Component.translatable(PREFIX + (getWidth() < 150 ? "match_short" : "similarity"), percentage()));
        }

        @Override protected void applyValue() {
            if (SparkFixConfig.structureFinderSimilarity() == percentage()) return;
            SparkFixConfig.setStructureFinderSimilarity(percentage());
            dirty = true;
        }

        @Override public boolean mouseReleased(MouseButtonEvent event) {
            boolean handled = super.mouseReleased(event);
            if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && dirty) saveValue();
            return handled;
        }

        @Override public boolean keyPressed(KeyEvent event) {
            if (active && isFocused() && (event.isLeft() || event.isRight())) {
                setValue(value + (event.isRight() ? 0.02 : -0.02));
                if (dirty) saveValue();
                return true;
            }
            return super.keyPressed(event);
        }

        @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) { return false; }

        private void saveValue() {
            SettingsSaveFeedback.saveNow();
            dirty = false;
        }
    }

    private static final class ScanWorkersSlider extends SettingsSlider {
        private boolean dirty;

        private ScanWorkersSlider(int x, int y, int width) {
            super(x, y, Math.max(1, width), 22, initialValue());
            setTooltip(Tooltip.create(Component.translatable("gui.spark_fix.structure_finder.scan_threads_hint")));
            updateMessage();
        }

        private static double initialValue() {
            int max = SparkFixConfig.structureFinderMaxScanThreads();
            return max <= 1 ? 0 : (SparkFixConfig.structureFinderScanThreads() - 1) / (double) (max - 1);
        }

        private int workers() {
            int max = SparkFixConfig.structureFinderMaxScanThreads();
            return max <= 1 ? 1 : Math.clamp(1 + (int) Math.round(value * (max - 1)), 1, max);
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.translatable("gui.spark_fix.structure_finder.scan_threads", workers()));
        }

        @Override
        protected void applyValue() {
            int workers = workers();
            int max = SparkFixConfig.structureFinderMaxScanThreads();
            value = max <= 1 ? 0 : (workers - 1) / (double) (max - 1);
            if (SparkFixConfig.structureFinderScanThreads() == workers) return;
            SparkFixConfig.setStructureFinderScanThreads(workers);
            dirty = true;
        }

        @Override
        public boolean mouseReleased(MouseButtonEvent event) {
            boolean handled = super.mouseReleased(event);
            if (event.button() == GLFW.GLFW_MOUSE_BUTTON_LEFT && dirty) {
                SettingsSaveFeedback.saveNow();
                dirty = false;
            }
            return handled;
        }

        @Override
        public boolean keyPressed(KeyEvent event) {
            if (active && isFocused() && (event.isLeft() || event.isRight())) {
                int max = SparkFixConfig.structureFinderMaxScanThreads();
                setValue(max <= 1 ? 0 : Math.clamp(Math.round(value * (max - 1)
                        + (event.isRight() ? 1 : -1)), 0, max - 1) / (double) (max - 1));
                if (dirty) {
                    SettingsSaveFeedback.saveNow();
                    dirty = false;
                }
                return true;
            }
            return super.keyPressed(event);
        }

        @Override
        public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
            return false;
        }
    }
}
